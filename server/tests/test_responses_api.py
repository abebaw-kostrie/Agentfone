"""Unit tests for OpenAI Responses API (/v1/responses) integration in LLMClient."""

from __future__ import annotations

import asyncio
import json

import httpx

from envo.config import Settings
from envo.llm_client import LLMClient
from envo.responses_api import build_responses_payload


def test_normalize_base_url_strips_endpoint_suffixes() -> None:
    s1 = Settings(llm_base_url="https://agentrouter.org/v1/responses", llm_api_key="sk-test", llm_model="gpt-6.2-sol")
    c1 = LLMClient(s1)
    assert c1.base_url == "https://agentrouter.org/v1"
    assert c1._base_url_prefers_responses is True
    assert c1._client.headers.get("user-agent") == "codex_cli_rs/0.34.0"
    assert c1._client.headers.get("x-api-key") == "sk-test"

    s2 = Settings(llm_base_url="https://agentrouter.org/v1/", llm_api_key="sk-test", llm_model="gpt-6.2-sol")
    c2 = LLMClient(s2)
    assert c2.base_url == "https://agentrouter.org/v1"
    assert c2._base_url_prefers_responses is False


def test_build_responses_payload_translates_messages_tools_and_orphan_outputs() -> None:
    messages = [
        {"role": "system", "content": "You are Envo."},
        {"role": "tool", "tool_call_id": "orphan_1", "name": "read_file", "content": "old output"},
        {"role": "user", "content": "Fix index.html"},
        {
            "role": "assistant",
            "content": "Checking file now.",
            "tool_calls": [
                {
                    "id": "call_abc",
                    "type": "function",
                    "function": {"name": "read_file", "arguments": '{"path":"index.html"}'},
                }
            ],
        },
        {"role": "tool", "tool_call_id": "call_abc", "name": "read_file", "content": "<html></html>"},
    ]
    tools = [
        {
            "type": "function",
            "function": {
                "name": "read_file",
                "description": "Read a file",
                "parameters": {"type": "object", "properties": {"path": {"type": "string"}}},
            },
        }
    ]
    payload = build_responses_payload(
        messages=messages,
        tools=tools,
        model="gpt-6.2-sol",
        enable_reasoning=True,
        reasoning_mode="summary",
        simplify_payload=False,
    )
    assert payload["model"] == "gpt-6.2-sol"
    assert payload["instructions"] == "You are Envo."
    assert payload["stream"] is True
    assert payload["reasoning"] == {"effort": "medium", "summary": "auto"}
    assert payload["tools"] == [
        {
            "type": "function",
            "name": "read_file",
            "description": "Read a file",
            "parameters": {
                "type": "object",
                "properties": {"path": {"type": "string"}},
                "required": [],
            },
        }
    ]
    types = [item["type"] for item in payload["input"]]
    # Orphan tool output becomes a safe user message; valid tool output stays function_call_output
    assert types == ["message", "message", "message", "function_call", "function_call_output"]
    assert payload["input"][-1]["call_id"] == "call_abc"


def test_stream_chat_responses_api_sse_tokens_thinking_and_tools() -> None:
    sse_events = [
        'event: response.reasoning_summary_text.delta\ndata: {"type":"response.reasoning_summary_text.delta","delta":"Planning edit..."}\n\n',
        'event: response.output_text.delta\ndata: {"type":"response.output_text.delta","delta":"Writing file now."}\n\n',
        'event: response.output_item.added\ndata: {"type":"response.output_item.added","output_index":1,"item":{"id":"fc_1","type":"function_call","call_id":"call_42","name":"write_file","arguments":""}}\n\n',
        'event: response.function_call_arguments.delta\ndata: {"type":"response.function_call_arguments.delta","output_index":1,"item_id":"fc_1","delta":"{\\"path\\":\\"app.js\\","}\n\n',
        'event: response.function_call_arguments.delta\ndata: {"type":"response.function_call_arguments.delta","output_index":1,"item_id":"fc_1","delta":"\\"content\\":\\"console.log(1)\\"}"}\n\n',
        'event: response.completed\ndata: {"type":"response.completed","response":{"id":"resp_1","usage":{"input_tokens":120,"output_tokens":45,"input_tokens_details":{"cached_tokens":60}}}}\n\n',
    ]
    seen_paths: list[str] = []

    def handler(request: httpx.Request) -> httpx.Response:
        seen_paths.append(request.url.path)
        return httpx.Response(
            200,
            headers={"content-type": "text/event-stream"},
            content="".join(sse_events).encode("utf-8"),
        )

    async def _run() -> None:
        settings = Settings(
            llm_base_url="https://agentrouter.org/v1",
            llm_api_key="sk-test",
            llm_model="gpt-6.2-sol",
        )
        client = LLMClient(settings)
        await client._client.aclose()
        client._client = httpx.AsyncClient(
            base_url=client.base_url,
            transport=httpx.MockTransport(handler),
        )
        tokens: list[str] = []
        thoughts: list[str] = []
        tool_snaps: list[dict] = []

        async def on_tok(t: str) -> None:
            tokens.append(t)

        async def on_thk(t: str) -> None:
            thoughts.append(t)

        async def on_td(snap: dict) -> None:
            tool_snaps.append(snap)

        res = await client.stream_chat(
            messages=[{"role": "user", "content": "create app.js"}],
            model="gpt-6.2-sol",
            on_token=on_tok,
            on_thinking=on_thk,
            on_tool_delta=on_td,
        )
        await client.close()

        assert seen_paths == ["/v1/responses"]
        assert "".join(thoughts) == "Planning edit..."
        assert "".join(tokens) == "Writing file now."
        assert res.content == "Writing file now."
        assert res.thinking == "Planning edit..."
        assert len(res.tool_calls) == 1
        assert res.tool_calls[0].id == "call_42"
        assert res.tool_calls[0].name == "write_file"
        assert res.tool_calls[0].parsed_arguments() == {"path": "app.js", "content": "console.log(1)"}
        assert res.prompt_tokens == 120
        assert res.completion_tokens == 45
        assert res.cached_tokens == 60
        assert any(s["name"] == "write_file" for s in tool_snaps)

    asyncio.run(_run())


def test_auto_fallback_from_chat_completions_400_to_responses_api() -> None:
    seen_paths: list[str] = []

    def handler(request: httpx.Request) -> httpx.Response:
        seen_paths.append(request.url.path)
        if request.url.path.endswith("/chat/completions"):
            return httpx.Response(
                400,
                json={"error": {"message": "Model custom-codex does not support /v1/chat/completions, please use /v1/responses instead."}},
            )
        return httpx.Response(
            200,
            headers={"content-type": "application/json"},
            json={
                "id": "resp_ok",
                "object": "response",
                "status": "completed",
                "output": [
                    {"type": "message", "role": "assistant", "content": [{"type": "output_text", "text": "Hello from responses!"}]}
                ],
                "usage": {"input_tokens": 10, "output_tokens": 5},
            },
        )

    async def _run() -> None:
        settings = Settings(
            llm_base_url="https://agentrouter.org/v1",
            llm_api_key="sk-test",
            llm_model="custom-model-x",
        )
        client = LLMClient(settings)
        await client._client.aclose()
        client._client = httpx.AsyncClient(
            base_url=client.base_url,
            transport=httpx.MockTransport(handler),
        )
        res = await client.stream_chat(
            messages=[{"role": "user", "content": "hi"}],
            model="custom-model-x",
        )
        await client.close()

        assert seen_paths == ["/v1/chat/completions", "/v1/responses"]
        assert res.content == "Hello from responses!"
        assert "custom-model-x" in client._responses_api_models

    asyncio.run(_run())
