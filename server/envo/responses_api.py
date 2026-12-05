# -*- coding: utf-8 -*-
"""OpenAI Responses API (/v1/responses) request translator and SSE/JSON stream consumer."""

from __future__ import annotations

import asyncio
import json
import time
from typing import Any, Awaitable, Callable

import httpx


def should_use_responses_api(
    model: str,
    *,
    base_url_prefers_responses: bool,
    known_responses_models: set[str],
) -> bool:
    """Return True if the model/gateway should call POST /responses instead of /chat/completions."""
    if base_url_prefers_responses or model in known_responses_models:
        return True
    model_low = (model or "").lower().split("/")[-1]
    if model_low.startswith(("gpt-6", "gpt-5")) or "codex" in model_low:
        return True
    return False


def _convert_user_content(content: Any) -> list[dict[str, Any]]:
    if isinstance(content, str):
        return [{"type": "input_text", "text": content}]
    if isinstance(content, list):
        blocks: list[dict[str, Any]] = []
        for blk in content:
            if not isinstance(blk, dict):
                continue
            btype = blk.get("type")
            if btype in {"text", "input_text"}:
                text = str(blk.get("text", ""))
                if text:
                    blocks.append({"type": "input_text", "text": text})
            elif btype == "image_url":
                img = blk.get("image_url")
                url = img.get("url") if isinstance(img, dict) else str(img or "")
                if url:
                    blocks.append({"type": "input_image", "image_url": url})
            elif btype == "input_image" and blk.get("image_url"):
                blocks.append({"type": "input_image", "image_url": blk["image_url"]})
        return blocks or [{"type": "input_text", "text": ""}]
    return [{"type": "input_text", "text": str(content or "")}]


def _convert_tools(tools: list[dict[str, Any]] | None) -> list[dict[str, Any]]:
    if not tools:
        return []
    out: list[dict[str, Any]] = []
    for t in tools:
        if not isinstance(t, dict):
            continue
        if t.get("type") == "function" and isinstance(t.get("function"), dict):
            fn = t["function"]
            raw_params = fn.get("parameters")
            params = dict(raw_params) if isinstance(raw_params, dict) else {"type": "object", "properties": {}, "required": []}
            if params.get("type") is None:
                params["type"] = "object"
            if not isinstance(params.get("properties"), dict):
                params["properties"] = {}
            if not isinstance(params.get("required"), list):
                params["required"] = []
            item: dict[str, Any] = {
                "type": "function",
                "name": fn.get("name", ""),
                "parameters": params,
            }
            if fn.get("description"):
                item["description"] = fn["description"]
            out.append(item)
        elif t.get("type") == "function" and t.get("name"):
            out.append(dict(t))
    return out


def build_responses_payload(
    *,
    messages: list[dict[str, Any]],
    tools: list[dict[str, Any]] | None,
    model: str,
    enable_reasoning: bool,
    reasoning_mode: str,
    simplify_payload: bool,
    cache_key: str | None = None,
    low_effort: str = "none",
    high_effort: str = "medium",
    cache_retention: str | None = None,
    max_output_tokens: int | None = None,
    previous_response_id: str | None = None,
) -> dict[str, Any]:
    """Translate Chat Completions messages & tools into an OpenAI Responses API payload."""
    instructions_parts: list[str] = []
    input_items: list[dict[str, Any]] = []
    seen_call_ids: set[str] = set()

    # Stateful chaining mode: when previous_response_id is supplied, only send the incremental
    # trailing tool outputs / user messages that occurred after the last assistant turn.
    use_prev_id = bool(previous_response_id and not simplify_payload)
    if use_prev_id:
        last_asst_idx = -1
        for idx, m in enumerate(messages):
            role = str(m.get("role") or "user")
            if role in {"system", "developer"}:
                content = m.get("content")
                if isinstance(content, str) and content.strip():
                    instructions_parts.append(content.strip())
                elif isinstance(content, list):
                    txt = "\n".join(
                        str(b.get("text", ""))
                        for b in content
                        if isinstance(b, dict) and b.get("text")
                    ).strip()
                    if txt:
                        instructions_parts.append(txt)
            elif role == "assistant":
                last_asst_idx = idx
        if last_asst_idx >= 0 and last_asst_idx < len(messages) - 1:
            last_asst = messages[last_asst_idx]
            for tc_i, tc in enumerate(last_asst.get("tool_calls") or []):
                if isinstance(tc, dict):
                    seen_call_ids.add(str(tc.get("id") or f"call_{last_asst_idx}_{tc_i}"))
            inc_items: list[dict[str, Any]] = []
            for m in messages[last_asst_idx + 1 :]:
                role = str(m.get("role") or "user")
                content = m.get("content")
                if role == "tool":
                    call_id = str(m.get("tool_call_id") or "")
                    out_str = content if isinstance(content, str) else json.dumps(content or "")
                    if call_id and call_id in seen_call_ids:
                        inc_items.append(
                            {
                                "type": "function_call_output",
                                "call_id": call_id,
                                "output": out_str,
                            }
                        )
                    else:
                        tname = str(m.get("name") or "tool")
                        inc_items.append(
                            {
                                "type": "message",
                                "role": "user",
                                "content": [{"type": "input_text", "text": f"[Tool output ({tname})]: {out_str}"}],
                            }
                        )
                elif role == "user":
                    inc_items.append(
                        {
                            "type": "message",
                            "role": "user",
                            "content": _convert_user_content(content),
                        }
                    )
            if inc_items:
                input_items = inc_items
            else:
                use_prev_id = False
        else:
            use_prev_id = False

    if not use_prev_id:
        instructions_parts = []
        seen_call_ids = set()
        for idx, m in enumerate(messages):
            role = str(m.get("role") or "user")
            content = m.get("content")

            if role in {"system", "developer"}:
                if isinstance(content, str) and content.strip():
                    instructions_parts.append(content.strip())
                elif isinstance(content, list):
                    txt = "\n".join(
                        str(b.get("text", ""))
                        for b in content
                        if isinstance(b, dict) and b.get("text")
                    ).strip()
                    if txt:
                        instructions_parts.append(txt)
                continue

            if role == "user":
                input_items.append(
                    {
                        "type": "message",
                        "role": "user",
                        "content": _convert_user_content(content),
                    }
                )
                continue

            if role == "assistant":
                if isinstance(content, str) and content:
                    input_items.append(
                        {
                            "type": "message",
                            "role": "assistant",
                            "content": [{"type": "output_text", "text": content}],
                        }
                    )
                elif isinstance(content, list):
                    txt = "\n".join(
                        str(b.get("text", ""))
                        for b in content
                        if isinstance(b, dict) and b.get("text")
                    )
                    if txt:
                        input_items.append(
                            {
                                "type": "message",
                                "role": "assistant",
                                "content": [{"type": "output_text", "text": txt}],
                            }
                        )

                for tc_i, tc in enumerate(m.get("tool_calls") or []):
                    if not isinstance(tc, dict):
                        continue
                    call_id = str(tc.get("id") or f"call_{idx}_{tc_i}")
                    fn = tc.get("function") or {}
                    name = str(fn.get("name") or tc.get("name") or "")
                    raw_args = fn.get("arguments") if "arguments" in fn else tc.get("arguments", "{}")
                    args_str = raw_args if isinstance(raw_args, str) else json.dumps(raw_args or {})
                    seen_call_ids.add(call_id)
                    input_items.append(
                        {
                            "type": "function_call",
                            "call_id": call_id,
                            "name": name,
                            "arguments": args_str,
                        }
                    )
                continue

            if role == "tool":
                call_id = str(m.get("tool_call_id") or "")
                out_str = content if isinstance(content, str) else json.dumps(content or "")
                if call_id and call_id in seen_call_ids:
                    input_items.append(
                        {
                            "type": "function_call_output",
                            "call_id": call_id,
                            "output": out_str,
                        }
                    )
                else:
                    tname = str(m.get("name") or "tool")
                    input_items.append(
                        {
                            "type": "message",
                            "role": "user",
                            "content": [{"type": "input_text", "text": f"[Tool output ({tname})]: {out_str}"}],
                        }
                    )

    if not input_items:
        input_items.append(
            {"type": "message", "role": "user", "content": [{"type": "input_text", "text": "Continue."}]}
        )

    payload: dict[str, Any] = {
        "model": model,
        "input": input_items,
        "stream": True,
    }
    if use_prev_id and previous_response_id:
        payload["previous_response_id"] = previous_response_id
    if instructions_parts:
        payload["instructions"] = "\n\n".join(instructions_parts)

    converted_tools = _convert_tools(tools)
    if converted_tools:
        payload["tools"] = converted_tools
        payload["tool_choice"] = "auto"

    if not simplify_payload and reasoning_mode != "none":
        eff_low = low_effort if low_effort in {"none", "minimal", "low"} else "low"
        eff_high = high_effort if high_effort in {"low", "medium", "high"} else "low"
        if reasoning_mode in {"detailed", "summary"}:
            payload["reasoning"] = (
                {"effort": eff_high, "summary": "auto"}
                if enable_reasoning
                else {"effort": eff_low}
            )
        elif reasoning_mode == "effort_only":
            payload["reasoning"] = {"effort": eff_high if enable_reasoning else eff_low}

    if not simplify_payload and max_output_tokens and int(max_output_tokens) > 0:
        payload["max_output_tokens"] = int(max_output_tokens)

    if not simplify_payload and cache_key:
        payload["prompt_cache_key"] = cache_key[:64]
        if cache_retention:
            payload["prompt_cache_retention"] = cache_retention

    return payload


def _extract_usage_from_response_obj(resp_obj: dict[str, Any]) -> tuple[int, int, int, int]:
    usage = resp_obj.get("usage")
    if not isinstance(usage, dict):
        return 0, 0, 0, 0
    prompt_tokens = int(usage.get("input_tokens") or usage.get("prompt_tokens") or 0)
    completion_tokens = int(usage.get("output_tokens") or usage.get("completion_tokens") or 0)
    cached_tokens = 0
    details = usage.get("input_tokens_details") or usage.get("prompt_tokens_details")
    if isinstance(details, dict) and details.get("cached_tokens"):
        cached_tokens = int(details["cached_tokens"])
    reasoning_tokens = 0
    out_details = usage.get("output_tokens_details") or usage.get("completion_tokens_details")
    if isinstance(out_details, dict) and out_details.get("reasoning_tokens"):
        reasoning_tokens = int(out_details["reasoning_tokens"])
    return prompt_tokens, completion_tokens, cached_tokens, reasoning_tokens


def _extract_incomplete_reason(resp_obj: dict[str, Any]) -> str:
    inc = resp_obj.get("incomplete_details")
    if isinstance(inc, dict) and inc.get("reason"):
        return str(inc["reason"])
    if str(resp_obj.get("status") or "").lower() == "incomplete":
        return "incomplete"
    return ""


async def _ingest_final_output_items(
    resp_obj: dict[str, Any],
    *,
    content_parts: list[str],
    thinking_parts: list[str],
    tc_builders: dict[int, dict[str, str]],
    on_token: Callable[[str], Awaitable[None]] | None,
    on_thinking: Callable[[str], Awaitable[None]] | None,
    on_tool_delta: Callable[[dict[str, Any]], Awaitable[None]] | None,
    build_tool_snapshot: Callable[[dict[str, str]], dict[str, Any]],
) -> None:
    """Fallback extraction from completed response.output when a relay omits streaming deltas."""
    output_items = resp_obj.get("output") or []
    if not isinstance(output_items, list):
        return

    had_text = bool(content_parts)
    had_thinking = bool(thinking_parts)
    had_tools = bool(tc_builders)

    for idx, item in enumerate(output_items):
        if not isinstance(item, dict):
            continue
        itype = item.get("type")
        if itype == "reasoning" and not had_thinking:
            pieces: list[str] = []
            for s in item.get("summary") or []:
                if isinstance(s, dict) and s.get("text"):
                    pieces.append(str(s["text"]))
                elif isinstance(s, str) and s.strip():
                    pieces.append(s)
            if not pieces:
                for c in item.get("content") or []:
                    if isinstance(c, dict) and c.get("text"):
                        pieces.append(str(c["text"]))
            if pieces:
                joined = "\n\n".join(pieces)
                thinking_parts.append(joined)
                if on_thinking:
                    await on_thinking(joined)
        elif itype == "message" and not had_text:
            for c in item.get("content") or []:
                if isinstance(c, dict) and c.get("type") in {"output_text", "text"} and c.get("text"):
                    piece = str(c["text"])
                    content_parts.append(piece)
                    if on_token:
                        await on_token(piece)
        elif itype == "function_call" and not had_tools:
            entry = {
                "id": str(item.get("call_id") or item.get("id") or f"call_{idx}_{int(time.time() * 1000)}"),
                "name": str(item.get("name") or ""),
                "arguments": str(item.get("arguments") or ""),
            }
            tc_builders[idx] = entry
            if on_tool_delta and entry["name"]:
                await on_tool_delta(build_tool_snapshot(entry))


async def consume_responses_stream(
    resp: httpx.Response,
    *,
    attempt_first_timeout: float,
    attempt_chunk_timeout: float,
    stall_error_cls: type[Exception],
    on_token: Callable[[str], Awaitable[None]] | None,
    on_thinking: Callable[[str], Awaitable[None]] | None,
    on_tool_delta: Callable[[dict[str, Any]], Awaitable[None]] | None,
    build_tool_snapshot: Callable[[dict[str, str]], dict[str, Any]],
) -> dict[str, Any]:
    """Consume an OpenAI Responses API streaming (or non-streaming JSON) HTTP response."""
    first_token_at: float | None = None
    content_parts: list[str] = []
    thinking_parts: list[str] = []
    tc_builders: dict[int, dict[str, str]] = {}
    item_id_to_idx: dict[str, int] = {}
    tc_last_emit: dict[int, float] = {}
    tc_last_target: dict[int, str] = {}
    prompt_tokens = 0
    completion_tokens = 0
    cached_tokens = 0
    reasoning_tokens = 0
    incomplete_reason = ""
    response_id = ""

    ctype = (resp.headers.get("content-type") or "").lower()
    if "application/json" in ctype and "text/event-stream" not in ctype:
        raw_body = (await resp.aread()).decode("utf-8", errors="replace")
        obj = json.loads(raw_body)
        if obj.get("error"):
            raise RuntimeError(f"Responses API error: {obj['error']}")
        first_token_at = time.monotonic()
        response_id = str(obj.get("id") or "")
        prompt_tokens, completion_tokens, cached_tokens, reasoning_tokens = _extract_usage_from_response_obj(obj)
        incomplete_reason = _extract_incomplete_reason(obj)
        await _ingest_final_output_items(
            obj,
            content_parts=content_parts,
            thinking_parts=thinking_parts,
            tc_builders=tc_builders,
            on_token=on_token,
            on_thinking=on_thinking,
            on_tool_delta=on_tool_delta,
            build_tool_snapshot=build_tool_snapshot,
        )
        return {
            "first_token_at": first_token_at,
            "content_parts": content_parts,
            "thinking_parts": thinking_parts,
            "tc_builders": tc_builders,
            "prompt_tokens": prompt_tokens,
            "completion_tokens": completion_tokens,
            "cached_tokens": cached_tokens,
            "reasoning_tokens": reasoning_tokens,
            "incomplete_reason": incomplete_reason,
            "response_id": response_id,
        }

    current_event_name = ""
    line_iter = resp.aiter_lines().__aiter__()
    while True:
        step_timeout = attempt_first_timeout if first_token_at is None else attempt_chunk_timeout
        try:
            raw_line = await asyncio.wait_for(line_iter.__anext__(), timeout=step_timeout)
        except StopAsyncIteration:
            break
        except asyncio.TimeoutError as exc:
            raise stall_error_cls(f"Relay stream stalled with no data for {step_timeout:.0f}s") from exc

        if not raw_line:
            current_event_name = ""
            continue
        if raw_line.startswith("event:"):
            current_event_name = raw_line[6:].strip()
            continue
        if not raw_line.startswith("data:"):
            continue
        data_str = raw_line[5:].strip()
        if data_str == "[DONE]":
            break
        try:
            chunk = json.loads(data_str)
        except json.JSONDecodeError:
            continue

        etype = str(chunk.get("type") or current_event_name or "")

        if etype in {"response.output_text.delta"}:
            piece = chunk.get("delta") or ""
            if piece:
                if first_token_at is None:
                    first_token_at = time.monotonic()
                content_parts.append(piece)
                if on_token:
                    await on_token(piece)
            continue

        if etype == "response.reasoning_summary_part.added":
            if thinking_parts and not "".join(thinking_parts).endswith("\n\n"):
                sep = "\n\n"
                thinking_parts.append(sep)
                if on_thinking:
                    await on_thinking(sep)
            continue

        if etype in {
            "response.reasoning_summary_text.delta",
            "response.reasoning_text.delta",
            "response.reasoning.delta",
        }:
            piece = chunk.get("delta") or ""
            if piece:
                if first_token_at is None:
                    first_token_at = time.monotonic()
                thinking_parts.append(piece)
                if on_thinking:
                    await on_thinking(piece)
            continue

        if etype in {"response.reasoning_summary_text.done", "response.reasoning_text.done"}:
            done_text = str(chunk.get("text") or "")
            if done_text and not "".join(thinking_parts).strip():
                if first_token_at is None:
                    first_token_at = time.monotonic()
                thinking_parts.append(done_text)
                if on_thinking:
                    await on_thinking(done_text)
            continue

        if etype == "response.output_item.added":
            item = chunk.get("item") or {}
            if item.get("type") == "function_call":
                if first_token_at is None:
                    first_token_at = time.monotonic()
                out_idx = int(chunk.get("output_index", len(tc_builders)))
                item_id = str(item.get("id") or "")
                if item_id:
                    item_id_to_idx[item_id] = out_idx
                entry = tc_builders.setdefault(
                    out_idx,
                    {
                        "id": str(item.get("call_id") or item_id or f"call_{out_idx}_{int(time.time() * 1000)}"),
                        "name": str(item.get("name") or ""),
                        "arguments": str(item.get("arguments") or ""),
                    },
                )
                if item.get("call_id"):
                    entry["id"] = str(item["call_id"])
                if item.get("name"):
                    entry["name"] = str(item["name"])
                if on_tool_delta and entry["name"]:
                    snap = build_tool_snapshot(entry)
                    tc_last_emit[out_idx] = time.monotonic()
                    tc_last_target[out_idx] = snap["target"]
                    await on_tool_delta(snap)
            continue

        if etype == "response.function_call_arguments.delta":
            if first_token_at is None:
                first_token_at = time.monotonic()
            item_id = str(chunk.get("item_id") or "")
            out_idx = (
                int(chunk["output_index"])
                if "output_index" in chunk and chunk["output_index"] is not None
                else item_id_to_idx.get(item_id, 0)
            )
            entry = tc_builders.setdefault(
                out_idx,
                {"id": item_id or f"call_{out_idx}_{int(time.time() * 1000)}", "name": "", "arguments": ""},
            )
            delta_args = chunk.get("delta") or ""
            if delta_args:
                entry["arguments"] += delta_args
            if on_tool_delta and entry["name"]:
                now_m = time.monotonic()
                last_t = tc_last_emit.get(out_idx, 0.0)
                if (now_m - last_t) >= 0.22:
                    snap = build_tool_snapshot(entry)
                    tc_last_emit[out_idx] = now_m
                    tc_last_target[out_idx] = snap["target"]
                    await on_tool_delta(snap)
                elif not tc_last_target.get(out_idx):
                    snap = build_tool_snapshot(entry)
                    if snap["target"]:
                        tc_last_emit[out_idx] = now_m
                        tc_last_target[out_idx] = snap["target"]
                        await on_tool_delta(snap)
            continue

        if etype == "response.function_call_arguments.done":
            item_id = str(chunk.get("item_id") or "")
            out_idx = (
                int(chunk["output_index"])
                if "output_index" in chunk and chunk["output_index"] is not None
                else item_id_to_idx.get(item_id, 0)
            )
            entry = tc_builders.setdefault(
                out_idx,
                {"id": item_id or f"call_{out_idx}_{int(time.time() * 1000)}", "name": "", "arguments": ""},
            )
            if chunk.get("name") and not entry["name"]:
                entry["name"] = str(chunk["name"])
            if chunk.get("arguments"):
                entry["arguments"] = str(chunk["arguments"])
            continue

        if etype == "response.output_item.done":
            item = chunk.get("item") or {}
            if item.get("type") == "reasoning" and not "".join(thinking_parts).strip():
                pieces: list[str] = []
                for s in item.get("summary") or []:
                    if isinstance(s, dict) and s.get("text"):
                        pieces.append(str(s["text"]))
                    elif isinstance(s, str) and s.strip():
                        pieces.append(s)
                if not pieces:
                    for c in item.get("content") or []:
                        if isinstance(c, dict) and c.get("text"):
                            pieces.append(str(c["text"]))
                if pieces:
                    if first_token_at is None:
                        first_token_at = time.monotonic()
                    joined = "\n\n".join(pieces)
                    thinking_parts.append(joined)
                    if on_thinking:
                        await on_thinking(joined)
            elif item.get("type") == "function_call":
                out_idx = int(chunk.get("output_index", item_id_to_idx.get(str(item.get("id") or ""), len(tc_builders))))
                entry = tc_builders.setdefault(
                    out_idx,
                    {
                        "id": str(item.get("call_id") or item.get("id") or f"call_{out_idx}_{int(time.time() * 1000)}"),
                        "name": "",
                        "arguments": "",
                    },
                )
                if item.get("call_id"):
                    entry["id"] = str(item["call_id"])
                if item.get("name"):
                    entry["name"] = str(item["name"])
                if item.get("arguments"):
                    entry["arguments"] = str(item["arguments"])
            continue

        if etype == "response.created":
            resp_obj = chunk.get("response") or chunk
            if isinstance(resp_obj, dict) and resp_obj.get("id"):
                response_id = str(resp_obj["id"])
            continue

        if etype in {"response.completed", "response.done", "response.incomplete"}:
            resp_obj = chunk.get("response") or chunk
            if isinstance(resp_obj, dict) and resp_obj.get("id"):
                response_id = str(resp_obj["id"])
            p_tok, c_tok, cache_tok, r_tok = _extract_usage_from_response_obj(resp_obj)
            prompt_tokens = p_tok or prompt_tokens
            completion_tokens = c_tok or completion_tokens
            cached_tokens = cache_tok or cached_tokens
            reasoning_tokens = r_tok or reasoning_tokens
            inc_r = _extract_incomplete_reason(resp_obj)
            if inc_r:
                incomplete_reason = inc_r
            elif etype == "response.incomplete" and not incomplete_reason:
                incomplete_reason = "incomplete"
            await _ingest_final_output_items(
                resp_obj,
                content_parts=content_parts,
                thinking_parts=thinking_parts,
                tc_builders=tc_builders,
                on_token=on_token,
                on_thinking=on_thinking,
                on_tool_delta=on_tool_delta,
                build_tool_snapshot=build_tool_snapshot,
            )
            continue

        if etype in {"response.failed", "error"}:
            err_obj = (chunk.get("response") or {}).get("error") or chunk.get("error") or chunk
            raise RuntimeError(f"Responses API error: {err_obj}")

    return {
        "first_token_at": first_token_at,
        "content_parts": content_parts,
        "thinking_parts": thinking_parts,
        "tc_builders": tc_builders,
        "prompt_tokens": prompt_tokens,
        "completion_tokens": completion_tokens,
        "cached_tokens": cached_tokens,
        "reasoning_tokens": reasoning_tokens,
        "incomplete_reason": incomplete_reason,
        "response_id": response_id,
    }
