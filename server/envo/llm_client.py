# -*- coding: utf-8 -*-
"""Pooled async OpenAI-compatible LLM client with streaming, index-based tool_call delta assembly, retries, and latency metrics."""

from __future__ import annotations

import asyncio
import json
import random
import re
import time
from dataclasses import dataclass, field
from typing import Any, AsyncIterator, Awaitable, Callable

import httpx

from envo.config import Settings
from envo.responses_api import (
    build_responses_payload,
    consume_responses_stream,
    should_use_responses_api,
)


@dataclass
class AssembledToolCall:
    id: str
    name: str
    arguments_raw: str

    def parsed_arguments(self) -> dict[str, Any]:
        if not self.arguments_raw.strip():
            return {}
        return json.loads(self.arguments_raw)


class StreamStallError(TimeoutError):
    """Raised when the upstream SSE stream stops producing chunks past the idle watchdog."""


def _supports_http2() -> bool:
    try:
        import h2  # noqa: F401
        return True
    except ImportError:
        return False


@dataclass
class StreamResult:
    content: str = ""
    thinking: str = ""
    tool_calls: list[AssembledToolCall] = field(default_factory=list)
    prompt_tokens: int = 0
    completion_tokens: int = 0
    cached_tokens: int = 0
    reasoning_tokens: int = 0
    incomplete_reason: str = ""
    response_id: str = ""
    ttft_ms: int = 0
    latency_ms: int = 0
    est_cost: float = 0.0
    model: str = ""


class LLMClient:
    """Single pooled async HTTP/2-capable client to the OpenAI-compatible relay with idle watchdog and failover."""

    # Conservative DeepSeek-class USD per 1M tokens estimate
    INPUT_PRICE_PER_1M = 0.27
    OUTPUT_PRICE_PER_1M = 1.10

    @staticmethod
    def _normalize_base_url(raw_url: str) -> str:
        url = (raw_url or "").strip().rstrip("/")
        for suffix in ("/responses", "/chat/completions"):
            if url.lower().endswith(suffix):
                url = url[: -len(suffix)].rstrip("/")
        return url

    def __init__(self, settings: Settings) -> None:
        self.settings = settings
        raw_primary = (settings.llm_base_url or "").strip().rstrip("/")
        self._base_url_prefers_responses = raw_primary.lower().endswith("/responses")
        self.base_url = self._normalize_base_url(raw_primary)
        self._http2_enabled = _supports_http2()
        self._client = self._build_http_client(self.base_url, settings.llm_api_key)

        # Optional secondary backup relay/model for automatic failover on 429/5xx/stalled streams
        raw_fb = (settings.llm_fallback_base_url or "").strip().rstrip("/")
        self._fallback_prefers_responses = raw_fb.lower().endswith("/responses")
        fb_url = self._normalize_base_url(raw_fb)
        fb_key = (settings.llm_fallback_api_key or "").strip() or settings.llm_api_key
        self._fallback_model: str = (settings.llm_fallback_model or "").strip()
        self._fallback_client: httpx.AsyncClient | None = (
            self._build_http_client(fb_url, fb_key) if fb_url else None
        )

        self._resolved_fast_model: str = settings.llm_model
        self._available_models: list[str] = []
        self._models_fetched_at: float = 0.0
        # Auto-detected relay parameter style for toggling reasoning per model:
        # "thinking_both" -> "enable_thinking" -> "thinking_obj" -> "reasoning_effort" -> "chat_template_kwargs" -> "none"
        self._thinking_param_mode: str = "thinking_both"
        self._model_thinking_param_mode: dict[str, str] = {}
        # Auto-detected Responses API reasoning style: "detailed" -> "summary" -> "effort_only" -> "none"
        self._responses_reasoning_mode: str = "detailed"
        # Models detected as requiring /v1/responses instead of /v1/chat/completions
        self._responses_api_models: set[str] = set()
        # Automatically disabled/downgraded per model if a relay rejects cache keys, effort levels, or max_output_tokens.
        # Non-thinking steps through none -> minimal -> low per model, and auto-steps if a relay silently ignores "none".
        self._prompt_cache_key_supported: bool = True
        self._prompt_cache_retention_supported: bool = True
        self._low_effort_levels: tuple[str, ...] = ("none", "minimal", "low")
        self._model_low_effort_idx: dict[str, int] = {}
        self._max_output_tokens_supported: bool = True
        self._previous_response_id_supported: bool = True
        # Models detected as text-only (automatically downgrade image_url blocks to OCR/metadata fallback)
        self._vision_unsupported_models: set[str] = set()

    def _current_low_effort(self, model: str) -> str:
        idx = self._model_low_effort_idx.get(model, 0)
        return self._low_effort_levels[min(max(0, idx), len(self._low_effort_levels) - 1)]

    def _advance_low_effort(self, model: str) -> bool:
        idx = self._model_low_effort_idx.get(model, 0)
        if idx < len(self._low_effort_levels) - 1:
            self._model_low_effort_idx[model] = idx + 1
            return True
        return False

    def _resolve_output_cap(
        self,
        *,
        target_model: str,
        enable_reasoning: bool,
        output_tier: str,
        explicit_cap: int | None,
        truncation_retries_used: int,
    ) -> int | None:
        if not self._max_output_tokens_supported:
            return None
        if truncation_retries_used > 0:
            return None
        if explicit_cap is not None and explicit_cap > 0:
            return int(explicit_cap)

        fast_cap = int(getattr(self.settings, "envo_fast_max_output_tokens", 0) or 0)
        edit_cap = int(getattr(self.settings, "envo_edit_max_output_tokens", 0) or 0)
        think_cap = int(getattr(self.settings, "envo_think_max_output_tokens", 0) or 0)

        if enable_reasoning or output_tier == "think":
            return think_cap if think_cap > 0 else None
        if output_tier == "edit":
            return edit_cap if edit_cap > 0 else None
        return fast_cap if fast_cap > 0 else None

    def _build_http_client(self, base_url: str, api_key: str) -> httpx.AsyncClient:
        headers = {
            "Authorization": f"Bearer {api_key}",
            "Content-Type": "application/json",
            "User-Agent": "OpenAI/Python 1.99.0",
        }
        if "agentrouter.org" in base_url.lower():
            headers["User-Agent"] = "codex_cli_rs/0.34.0"
            headers["x-api-key"] = api_key
        return httpx.AsyncClient(
            base_url=base_url,
            http2=self._http2_enabled,
            headers=headers,
            limits=httpx.Limits(max_connections=40, max_keepalive_connections=20, keepalive_expiry=90.0),
            timeout=httpx.Timeout(connect=15.0, read=180.0, write=30.0, pool=15.0),
        )

    async def close(self) -> None:
        await self._client.aclose()
        if self._fallback_client is not None:
            await self._fallback_client.aclose()

    def has_failover(self) -> bool:
        return self._fallback_client is not None or bool(self._fallback_model)

    def get_cached_models(self) -> list[str]:
        configured: list[str] = []
        for m in (self.settings.llm_model, self.settings.llm_planner_model):
            clean = (m or "").strip()
            if clean and clean not in configured:
                configured.append(clean)
        if self._available_models:
            merged = list(configured)
            for m in self._available_models:
                if m and m not in merged:
                    merged.append(m)
            return merged
        return configured

    async def discover_models(self, *, force: bool = False) -> list[str]:
        if not force and self._available_models and (time.monotonic() - self._models_fetched_at) < 600.0:
            return self.get_cached_models()
        configured_extras: list[str] = []
        for m in (self.settings.llm_model, self.settings.llm_planner_model):
            clean = (m or "").strip()
            if clean and clean not in configured_extras:
                configured_extras.append(clean)
        if not self.settings.llm_api_key or self.settings.llm_api_key in {
            "REPLACE_WITH_YOUR_RELAY_API_KEY",
            "REPLACE_WITH_YOUR_AGENTROUTER_API_KEY",
        }:
            return configured_extras
        try:
            resp = await self._client.get("/models", timeout=5.0)
            resp.raise_for_status()
            data = resp.json()
            ids = [m["id"] for m in data.get("data", []) if isinstance(m, dict) and "id" in m]
            # Always keep the exact models configured in .env at the front; never fabricate models not in .env/relay.
            merged: list[str] = []
            for m in [*configured_extras, *ids]:
                if m and m not in merged:
                    merged.append(m)
            self._available_models = merged
            self._models_fetched_at = time.monotonic()
            if not self._resolved_fast_model and merged:
                if (self.settings.llm_model or "").strip():
                    self._resolved_fast_model = self.settings.llm_model.strip()
                else:
                    preferred = next(
                        (m for m in merged if "flash" in m.lower() or "sol" in m.lower()),
                        merged[0],
                    )
                    self._resolved_fast_model = preferred
            return list(merged)
        except Exception:
            if not self._available_models and configured_extras:
                self._available_models = configured_extras
            return self.get_cached_models()

    def fast_model(self) -> str:
        # Envo-V1 Flash -> ALWAYS honor explicit LLM_MODEL from .env first.
        configured = (self.settings.llm_model or "").strip()
        if configured:
            return configured
        if (self._resolved_fast_model or "").strip():
            return self._resolved_fast_model.strip()
        if self._available_models:
            return self._available_models[0]
        return "gpt-6.2-sol"

    def planner_model(self) -> str:
        # Envo-V1 Pro -> ALWAYS honor explicit LLM_PLANNER_MODEL from .env first (even if it is gpt-6.2-sol!).
        configured = (self.settings.llm_planner_model or "").strip()
        if configured:
            return configured
        fast = self.fast_model()
        if self._available_models:
            other_pro = next(
                (
                    m
                    for m in self._available_models
                    if m.lower() != fast.lower()
                    and any(k in m.lower() for k in ("pro", "reasoner", "-r1", "opus", "astra", "sol"))
                ),
                None,
            )
            if other_pro:
                return other_pro
        return fast

    def estimate_cost(
        self,
        prompt_tokens: int,
        completion_tokens: int,
        *,
        model: str = "",
        cached_tokens: int = 0,
    ) -> float:
        m_low = (model or "").lower()
        if "gpt-6.2-astra" in m_low:
            in_rate, cache_rate, out_rate = 8.0, 0.40, 40.0
        elif "gpt-6.2-sol" in m_low:
            in_rate, cache_rate, out_rate = 2.0, 0.10, 10.0
        else:
            in_rate, cache_rate, out_rate = self.INPUT_PRICE_PER_1M, self.INPUT_PRICE_PER_1M * 0.1, self.OUTPUT_PRICE_PER_1M
        cached = max(0, min(cached_tokens, prompt_tokens))
        uncached = max(0, prompt_tokens - cached)
        return round(
            (uncached / 1_000_000.0) * in_rate
            + (cached / 1_000_000.0) * cache_rate
            + (completion_tokens / 1_000_000.0) * out_rate,
            6,
        )

    @staticmethod
    def estimate_tokens(text: Any) -> int:
        # Fast ~4 chars/token heuristic for budget tracking when relay omits usage
        if isinstance(text, str):
            return max(1, len(text) // 4)
        if isinstance(text, list):
            total = 0
            for item in text:
                if isinstance(item, dict):
                    if item.get("type") == "image_url":
                        total += 765
                    elif "content" in item:
                        total += LLMClient.estimate_tokens(item["content"])
                        if item.get("tool_calls"):
                            total += max(1, len(json.dumps(item["tool_calls"])) // 4)
                    else:
                        total += LLMClient.estimate_tokens(str(item.get("text", "")))
                else:
                    total += LLMClient.estimate_tokens(str(item))
            return max(1, total)
        return max(1, len(str(text)) // 4)

    @staticmethod
    def _has_multimodal_blocks(messages: list[dict[str, Any]]) -> bool:
        for m in messages:
            content = m.get("content")
            if isinstance(content, list) and any(
                isinstance(b, dict) and b.get("type") == "image_url" for b in content
            ):
                return True
        return False

    @classmethod
    def _sanitize_schema_node(cls, node: Any) -> Any:
        """Recursively ensure every JSON Schema object node has a dict `properties` and a list `required` (never null/missing)."""
        if isinstance(node, list):
            return [cls._sanitize_schema_node(item) for item in node]
        if not isinstance(node, dict):
            return node
        out: dict[str, Any] = {}
        for k, v in node.items():
            if k == "required":
                if isinstance(v, list):
                    out[k] = [str(x) for x in v if x is not None]
                else:
                    out[k] = []
            elif k == "properties":
                if isinstance(v, dict):
                    out[k] = {pk: cls._sanitize_schema_node(pv) for pk, pv in v.items()}
                else:
                    out[k] = {}
            else:
                out[k] = cls._sanitize_schema_node(v)
        if out.get("type") == "object":
            if not isinstance(out.get("properties"), dict):
                out["properties"] = {}
            if not isinstance(out.get("required"), list):
                out["required"] = []
        return out

    @classmethod
    def _sanitize_tools_for_wire(cls, tools: list[dict[str, Any]] | None) -> list[dict[str, Any]] | None:
        if not tools:
            return tools
        cleaned: list[dict[str, Any]] = []
        for tool in tools:
            if not isinstance(tool, dict):
                continue
            t_copy = dict(tool)
            fn = t_copy.get("function")
            if isinstance(fn, dict):
                fn_copy = dict(fn)
                raw_params = fn_copy.get("parameters")
                if not isinstance(raw_params, dict):
                    raw_params = {"type": "object", "properties": {}, "required": []}
                else:
                    raw_params = cls._sanitize_schema_node(raw_params)
                    if raw_params.get("type") is None:
                        raw_params["type"] = "object"
                    if not isinstance(raw_params.get("properties"), dict):
                        raw_params["properties"] = {}
                    if not isinstance(raw_params.get("required"), list):
                        raw_params["required"] = []
                fn_copy["parameters"] = raw_params
                t_copy["function"] = fn_copy
            cleaned.append(t_copy)
        return cleaned

    @staticmethod
    def _normalize_tool_arguments(raw_args: Any) -> str:
        """Guarantee tool_call.function.arguments is always a valid JSON object string so strict relays never drop tool_use blocks."""
        if isinstance(raw_args, dict):
            return json.dumps(raw_args, ensure_ascii=True)
        if raw_args is None:
            return "{}"
        s = str(raw_args).strip()
        if not s:
            return "{}"
        try:
            parsed = json.loads(s)
            if isinstance(parsed, dict):
                return s
            return json.dumps({"_raw_args": parsed}, ensure_ascii=True)
        except Exception:
            return json.dumps({"_raw_invalid_args": s[:1000]}, ensure_ascii=True)

    @staticmethod
    def _sanitize_messages_for_wire(
        messages: list[dict[str, Any]],
        *,
        flatten_images: bool,
        include_reasoning_content: bool = False,
        nonempty_reasoning_placeholder: bool = False,
        flatten_tool_ids: set[str] | None = None,
        flatten_all_tools: bool = False,
    ) -> list[dict[str, Any]]:
        def _resolve_rc(msg_obj: dict[str, Any], *, has_tool_calls: bool) -> str:
            raw_rc = str(msg_obj.get("reasoning_content") or "").strip()
            if raw_rc:
                return raw_rc
            if has_tool_calls or nonempty_reasoning_placeholder:
                return "Proceeding with tool execution." if has_tool_calls else "Proceeding with direct response."
            return ""

        normalized: list[dict[str, Any]] = []
        for m in messages:
            copy_m = dict(m)
            content = m.get("content")
            if isinstance(content, list):
                if flatten_images:
                    text_parts: list[str] = []
                    for blk in content:
                        if not isinstance(blk, dict):
                            continue
                        btype = blk.get("type")
                        if btype == "text":
                            t = str(blk.get("text", ""))
                            if t:
                                text_parts.append(t)
                        elif btype == "image_url":
                            fb = str(blk.get("_fallback_text") or "[Attached image]").strip()
                            text_parts.append(f"<attached_image_ocr_fallback>\n{fb}\n</attached_image_ocr_fallback>")
                    copy_m["content"] = "\n\n".join(text_parts)
                else:
                    wire_blocks: list[dict[str, Any]] = []
                    for blk in content:
                        if not isinstance(blk, dict):
                            continue
                        # Strip internal helper keys (like _fallback_text) before JSON serialization
                        wire_blocks.append({k: v for k, v in blk.items() if not k.startswith("_")})
                    copy_m["content"] = wire_blocks
            normalized.append(copy_m)

        # Index all role=="tool" messages by tool_call_id so we can guarantee strict
        # assistant(tool_calls) -> tool(tool_call_id) adjacency and self-heal stopped/cancelled tool calls.
        tool_msgs_by_id: dict[str, dict[str, Any]] = {}
        for m in normalized:
            if m.get("role") == "tool":
                tc_id = str(m.get("tool_call_id") or "").strip()
                if tc_id and tc_id not in tool_msgs_by_id:
                    t_content = m.get("content")
                    if isinstance(t_content, list):
                        t_content = "\n".join(
                            str(b.get("text", "")) for b in t_content if isinstance(b, dict) and b.get("text")
                        )
                    t_text = str(t_content) if t_content is not None else ""
                    if not t_text:
                        t_text = "(no output)"
                    tool_msgs_by_id[tc_id] = {
                        "role": "tool",
                        "tool_call_id": tc_id,
                        "name": str(m.get("name") or "tool").strip() or "tool",
                        "content": t_text,
                    }

        paired: list[dict[str, Any]] = []
        seen_tc_ids: set[str] = set()
        bad_ids_low = {x.lower() for x in (flatten_tool_ids or set())}
        for m in normalized:
            role = m.get("role")
            if role == "tool":
                # Handled immediately after its parent assistant(tool_calls) message below;
                # any orphaned tool output without a preceding assistant tool_call is safely dropped.
                continue
            raw_tcs = m.get("tool_calls")
            if isinstance(raw_tcs, str) and raw_tcs.strip():
                try:
                    raw_tcs = json.loads(raw_tcs)
                except Exception:
                    raw_tcs = None
            if role == "assistant" and isinstance(raw_tcs, list) and raw_tcs:
                valid_tcs: list[dict[str, Any]] = []
                follow_up_tools: list[dict[str, Any]] = []
                for tc in raw_tcs:
                    if not isinstance(tc, dict):
                        continue
                    tc_id = str(tc.get("id") or "").strip()
                    if not tc_id or tc_id in seen_tc_ids:
                        continue
                    seen_tc_ids.add(tc_id)
                    fn_obj = tc.get("function") if isinstance(tc.get("function"), dict) else {}
                    tc_name = str(fn_obj.get("name") or "tool").strip() or "tool"
                    norm_args = LLMClient._normalize_tool_arguments(fn_obj.get("arguments"))
                    clean_tc = {
                        "id": tc_id,
                        "type": "function",
                        "function": {"name": tc_name, "arguments": norm_args},
                    }
                    valid_tcs.append(clean_tc)
                    matched_tool = tool_msgs_by_id.pop(tc_id, None)
                    if matched_tool is not None:
                        matched_copy = dict(matched_tool)
                        matched_copy["name"] = tc_name
                        follow_up_tools.append(matched_copy)
                    else:
                        # Self-heal cancelled/interrupted tool calls so the relay never fails with HTTP 400
                        follow_up_tools.append(
                            {
                                "role": "tool",
                                "tool_call_id": tc_id,
                                "name": tc_name,
                                "content": "[Tool execution was stopped or interrupted before output was recorded.]",
                            }
                        )
                if valid_tcs:
                    should_flatten = flatten_all_tools or (
                        bool(bad_ids_low) and any(tc["id"].lower() in bad_ids_low for tc in valid_tcs)
                    )
                    if should_flatten:
                        call_lines = [
                            f"[Tool call `{tc['function']['name']}`: {tc['function']['arguments'][:400]}]"
                            for tc in valid_tcs
                        ]
                        base_text = str(m.get("content") or "").strip()
                        asst_text = "\n".join(p for p in [base_text, *call_lines] if p) or "[Invoked tools]"
                        m_copy: dict[str, Any] = {"role": "assistant", "content": asst_text}
                        if include_reasoning_content:
                            m_copy["reasoning_content"] = _resolve_rc(m, has_tool_calls=False)
                        paired.append(m_copy)
                        result_blocks = [
                            f"[Tool result for `{t.get('name', 'tool')}`]:\n{str(t.get('content') or '(no output)')}"
                            for t in follow_up_tools
                        ]
                        paired.append({"role": "user", "content": "\n\n".join(result_blocks)})
                    else:
                        m_copy = dict(m)
                        m_copy["tool_calls"] = valid_tcs
                        if include_reasoning_content:
                            m_copy["reasoning_content"] = _resolve_rc(m_copy, has_tool_calls=True)
                        else:
                            m_copy.pop("reasoning_content", None)
                        paired.append(m_copy)
                        paired.extend(follow_up_tools)
                else:
                    m_copy = dict(m)
                    m_copy.pop("tool_calls", None)
                    if include_reasoning_content:
                        m_copy["reasoning_content"] = _resolve_rc(m_copy, has_tool_calls=False)
                    else:
                        m_copy.pop("reasoning_content", None)
                    paired.append(m_copy)
                continue
            if role == "assistant":
                m_copy = dict(m)
                m_copy.pop("tool_calls", None)
                if include_reasoning_content:
                    m_copy["reasoning_content"] = _resolve_rc(m_copy, has_tool_calls=False)
                else:
                    m_copy.pop("reasoning_content", None)
                paired.append(m_copy)
                continue
            paired.append(m)

        cleaned: list[dict[str, Any]] = []
        for copy_m in paired:
            # Merge consecutive user messages (e.g. after failed/cancelled turns or flattened tools)
            if (
                cleaned
                and copy_m.get("role") == "user"
                and cleaned[-1].get("role") == "user"
                and not copy_m.get("tool_call_id")
                and not cleaned[-1].get("tool_call_id")
            ):
                prev_c = cleaned[-1].get("content")
                cur_c = copy_m.get("content")
                if isinstance(prev_c, str) and isinstance(cur_c, str):
                    cleaned[-1]["content"] = f"{prev_c}\n\n{cur_c}".strip() if prev_c else cur_c
                    continue
                if isinstance(prev_c, list) and isinstance(cur_c, str):
                    cleaned[-1]["content"] = [*prev_c, {"type": "text", "text": cur_c}]
                    continue
                if isinstance(prev_c, str) and isinstance(cur_c, list):
                    cleaned[-1]["content"] = [{"type": "text", "text": prev_c}, *cur_c]
                    continue
                if isinstance(prev_c, list) and isinstance(cur_c, list):
                    cleaned[-1]["content"] = [*prev_c, *cur_c]
                    continue
            # Merge consecutive assistant messages when the prior one has no tool_calls so
            # Anthropic-bridged relays never see back-to-back assistant turns before a tool_result.
            if (
                cleaned
                and copy_m.get("role") == "assistant"
                and cleaned[-1].get("role") == "assistant"
                and not cleaned[-1].get("tool_calls")
            ):
                prev_text = str(cleaned[-1].get("content") or "").strip()
                cur_text = str(copy_m.get("content") or "").strip()
                merged_text = f"{prev_text}\n\n{cur_text}".strip() if (prev_text and cur_text) else (prev_text or cur_text)
                prev_rc = str(cleaned[-1].get("reasoning_content") or "").strip()
                cur_rc = str(copy_m.get("reasoning_content") or "").strip()
                merged_rc = f"{prev_rc}\n\n{cur_rc}".strip() if (prev_rc and cur_rc) else (prev_rc or cur_rc)
                merged_asst = dict(copy_m)
                merged_asst["content"] = merged_text
                if include_reasoning_content:
                    if not merged_rc and (bool(merged_asst.get("tool_calls")) or nonempty_reasoning_placeholder):
                        merged_rc = (
                            "Proceeding with tool execution."
                            if merged_asst.get("tool_calls")
                            else "Proceeding with direct response."
                        )
                    merged_asst["reasoning_content"] = merged_rc
                else:
                    merged_asst.pop("reasoning_content", None)
                cleaned[-1] = merged_asst
                continue
            cleaned.append(copy_m)

        # Ensure the first non-system message is role=="user" (strictly required by Anthropic-bridged relays)
        first_non_sys = next((i for i, msg in enumerate(cleaned) if msg.get("role") != "system"), None)
        if first_non_sys is not None and cleaned[first_non_sys].get("role") == "assistant":
            cleaned.insert(first_non_sys, {"role": "user", "content": "[Continue conversation]"})
        return cleaned

    def _apply_thinking_params(
        self,
        payload: dict[str, Any],
        enable_reasoning: bool,
        mode: str,
        *,
        low_effort: str = "none",
    ) -> None:
        if mode == "thinking_both":
            payload["thinking"] = {"type": "enabled" if enable_reasoning else "disabled"}
            payload["enable_thinking"] = bool(enable_reasoning)
        elif mode == "enable_thinking":
            payload["enable_thinking"] = bool(enable_reasoning)
        elif mode == "thinking_obj":
            payload["thinking"] = {"type": "enabled" if enable_reasoning else "disabled"}
        elif mode == "reasoning_effort":
            payload["reasoning_effort"] = "medium" if enable_reasoning else low_effort
        elif mode == "chat_template_kwargs":
            payload["chat_template_kwargs"] = {
                "thinking": bool(enable_reasoning),
                "enable_thinking": bool(enable_reasoning),
            }

    @staticmethod
    def _extract_partial_json_string(raw: str, key: str) -> str | None:
        """Extract a string field from an in-progress (possibly incomplete) JSON object."""
        marker = f'"{key}"'
        pos = raw.find(marker)
        if pos < 0:
            return None
        i = pos + len(marker)
        n = len(raw)
        while i < n and raw[i] in " \t\r\n:":
            i += 1
        if i >= n or raw[i] != '"':
            return None
        i += 1
        out: list[str] = []
        while i < n:
            ch = raw[i]
            if ch == '"':
                break
            if ch == "\\" and i + 1 < n:
                nxt = raw[i + 1]
                if nxt == "n":
                    out.append("\n")
                    i += 2
                    continue
                if nxt == "r":
                    i += 2
                    continue
                if nxt == "t":
                    out.append("\t")
                    i += 2
                    continue
                if nxt in {'"', "\\", "/"}:
                    out.append(nxt)
                    i += 2
                    continue
                if nxt == "u" and i + 5 < n:
                    hex_part = raw[i + 2 : i + 6]
                    try:
                        out.append(chr(int(hex_part, 16)))
                        i += 6
                        continue
                    except ValueError:
                        pass
            out.append(ch)
            i += 1
        return "".join(out)

    @classmethod
    def _build_tool_delta_snapshot(cls, entry: dict[str, str]) -> dict[str, Any]:
        name = entry.get("name", "")
        raw_args = entry.get("arguments", "")
        target = (
            cls._extract_partial_json_string(raw_args, "path")
            or cls._extract_partial_json_string(raw_args, "command")
            or cls._extract_partial_json_string(raw_args, "title")
            or cls._extract_partial_json_string(raw_args, "query")
            or cls._extract_partial_json_string(raw_args, "url")
            or ""
        )
        preview_code = ""
        if name == "apply_patch":
            preview_code = cls._extract_partial_json_string(raw_args, "patch") or ""
            if not target and preview_code:
                from envo.patcher import extract_patch_targets

                t_list = extract_patch_targets(preview_code)
                if t_list:
                    target = ", ".join(t_list[:3]) + (f" (+{len(t_list) - 3})" if len(t_list) > 3 else "")
        elif name in {"write_file", "edit_file", "multi_edit"}:
            preview_code = (
                cls._extract_partial_json_string(raw_args, "content")
                or cls._extract_partial_json_string(raw_args, "new_str")
                or ""
            )
        elif name in {"generate_pdf", "generate_docx", "generate_html_report"}:
            preview_code = (
                cls._extract_partial_json_string(raw_args, "markdown")
                or cls._extract_partial_json_string(raw_args, "html")
                or ""
            )
        elif name in {"run_command", "task_start"} and target:
            preview_code = f"$ {target}"

        line_count = (preview_code.count("\n") + 1) if preview_code else 0
        tail_code = preview_code[-4500:] if len(preview_code) > 4500 else preview_code
        return {
            "tool_id": entry.get("id", ""),
            "name": name,
            "target": target[:220],
            "preview_code": tail_code,
            "line_count": line_count,
            "char_count": len(raw_args),
        }

    async def stream_chat(
        self,
        *,
        messages: list[dict[str, Any]],
        tools: list[dict[str, Any]] | None = None,
        model: str | None = None,
        enable_reasoning: bool = False,
        output_tier: str = "fast",
        max_output_tokens: int | None = None,
        on_token: Callable[[str], Awaitable[None]] | None = None,
        on_thinking: Callable[[str], Awaitable[None]] | None = None,
        on_tool_delta: Callable[[dict[str, Any]], Awaitable[None]] | None = None,
        on_retry: Callable[[int, int, str], Awaitable[None]] | None = None,
        max_retries: int = 3,
        idle_timeout_sec: float | None = None,
        cache_key: str | None = None,
        previous_response_id: str | None = None,
    ) -> StreamResult:
        primary_model = model or self.fast_model()
        targets: list[tuple[httpx.AsyncClient, str, str]] = [
            (self._client, primary_model, "primary"),
        ]
        # Configure automatic backup failover target if secondary relay or fallback model is set
        if self._fallback_client is not None:
            targets.append((self._fallback_client, self._fallback_model or primary_model, "fallback_relay"))
        elif self._fallback_model and self._fallback_model != primary_model:
            targets.append((self._client, self._fallback_model, "fallback_model"))

        last_err: Exception | None = None
        for idx, (client, target_model, target_label) in enumerate(targets):
            if idx > 0 and on_retry:
                await on_retry(1, max_retries, f"Failing over to {target_model} ({target_label})")
            try:
                return await self._stream_chat_single_target(
                    client=client,
                    messages=messages,
                    tools=tools,
                    target_model=target_model,
                    enable_reasoning=enable_reasoning,
                    output_tier=output_tier,
                    max_output_tokens=max_output_tokens,
                    on_token=on_token,
                    on_thinking=on_thinking,
                    on_tool_delta=on_tool_delta,
                    on_retry=on_retry,
                    max_retries=max_retries if idx == 0 else max(1, max_retries - 1),
                    idle_timeout_sec=idle_timeout_sec,
                    cache_key=cache_key,
                    previous_response_id=previous_response_id if idx == 0 else None,
                )
            except asyncio.CancelledError:
                raise
            except Exception as exc:
                last_err = exc
                continue

        raise RuntimeError(f"LLM relay request failed after retries & failover: {last_err}")

    async def _stream_chat_single_target(
        self,
        *,
        client: httpx.AsyncClient,
        messages: list[dict[str, Any]],
        tools: list[dict[str, Any]] | None,
        target_model: str,
        enable_reasoning: bool,
        output_tier: str = "fast",
        max_output_tokens: int | None = None,
        on_token: Callable[[str], Awaitable[None]] | None = None,
        on_thinking: Callable[[str], Awaitable[None]] | None = None,
        on_tool_delta: Callable[[dict[str, Any]], Awaitable[None]] | None = None,
        on_retry: Callable[[int, int, str], Awaitable[None]] | None = None,
        max_retries: int = 3,
        idle_timeout_sec: float | None = None,
        cache_key: str | None = None,
        previous_response_id: str | None = None,
    ) -> StreamResult:
        has_images = self._has_multimodal_blocks(messages)
        flatten_images = has_images and (target_model in self._vision_unsupported_models)

        chunk_idle_timeout = float(
            idle_timeout_sec
            if idle_timeout_sec is not None
            else getattr(self.settings, "envo_stream_idle_timeout_sec", 90.0)
        )
        chunk_idle_timeout = max(0.05, chunk_idle_timeout)
        # Relays often buffer large write_file tool-call payloads or reasoning transitions for 30-75s;
        # keep generous defaults while preserving tiny explicit values used in unit tests.
        if idle_timeout_sec is None and chunk_idle_timeout >= 5.0:
            chunk_idle_timeout = max(chunk_idle_timeout, 75.0)
        first_chunk_timeout = (
            max(chunk_idle_timeout, 120.0 if enable_reasoning else 90.0)
            if chunk_idle_timeout >= 5.0
            else chunk_idle_timeout
        )

        model_low = target_model.lower().split("/")[-1]
        is_openai_reasoning_family = model_low.startswith(("gpt-", "o1", "o3", "o4"))
        fallback_order = (
            ["reasoning_effort", "none"]
            if is_openai_reasoning_family
            else ["thinking_both", "enable_thinking", "thinking_obj", "reasoning_effort", "chat_template_kwargs", "none"]
        )
        saved_mode = self._model_thinking_param_mode.get(target_model, self._thinking_param_mode)
        mode_idx = fallback_order.index(saved_mode) if saved_mode in fallback_order else 0
        resp_reasoning_order = ["detailed", "summary", "effort_only", "none"]
        resp_mode_idx = (
            resp_reasoning_order.index(self._responses_reasoning_mode)
            if self._responses_reasoning_mode in resp_reasoning_order
            else 0
        )
        client_prefers_responses = (
            self._base_url_prefers_responses
            if client is self._client
            else self._fallback_prefers_responses
        )

        last_err: Exception | None = None
        compat_retries_used = 0
        truncation_retries_used = 0
        active_prev_id: str | None = (
            previous_response_id if (previous_response_id and self._previous_response_id_supported) else None
        )
        stalled_before = False
        server_5xx_before = False
        disable_parallel_tools_retry = False
        force_reasoning_content: bool | None = None
        force_nonempty_rc = False
        flatten_tool_ids: set[str] = set()
        flatten_all_tools = False
        wire_tools = self._sanitize_tools_for_wire(tools)
        attempt = 0
        while attempt < max_retries:
            use_responses = should_use_responses_api(
                target_model,
                base_url_prefers_responses=client_prefers_responses,
                known_responses_models=self._responses_api_models,
            )
            current_mode = fallback_order[min(mode_idx, len(fallback_order) - 1)]
            current_resp_mode = resp_reasoning_order[min(resp_mode_idx, len(resp_reasoning_order) - 1)]
            # If the relay stalled or returned 5xx while extra extensions were active, simplify on final retry
            simplify_payload = (stalled_before or server_5xx_before) and attempt >= max_retries - 1
            attempt_reasoning = enable_reasoning and not simplify_payload
            attempt_chunk_timeout = (
                chunk_idle_timeout * (1.0 + 0.3 * attempt)
                if chunk_idle_timeout >= 5.0
                else chunk_idle_timeout
            )
            attempt_first_timeout = (
                max(first_chunk_timeout, attempt_chunk_timeout)
                if chunk_idle_timeout >= 5.0
                else first_chunk_timeout
            )
            include_rc = (
                force_reasoning_content
                if force_reasoning_content is not None
                else (
                    not use_responses
                    and (
                        attempt_reasoning
                        or any(k in model_low for k in ("deepseek", "reasoner", "-r1", "qwq", "glm"))
                    )
                )
            )
            wire_messages = self._sanitize_messages_for_wire(
                messages,
                flatten_images=flatten_images,
                include_reasoning_content=include_rc,
                nonempty_reasoning_placeholder=force_nonempty_rc,
                flatten_tool_ids=flatten_tool_ids,
                flatten_all_tools=flatten_all_tools,
            )
            eff_low_val = self._current_low_effort(target_model)
            out_cap = self._resolve_output_cap(
                target_model=target_model,
                enable_reasoning=attempt_reasoning if truncation_retries_used == 0 else False,
                output_tier=output_tier,
                explicit_cap=max_output_tokens,
                truncation_retries_used=truncation_retries_used,
            )
            if use_responses:
                endpoint = "/responses"
                is_pro_tier = any(k in (target_model or "").lower() for k in ("astra", "pro", "o1", "o3"))
                eff_high_val = "medium" if is_pro_tier else "medium"
                payload = build_responses_payload(
                    messages=wire_messages,
                    tools=wire_tools,
                    model=target_model,
                    enable_reasoning=attempt_reasoning if truncation_retries_used == 0 else False,
                    reasoning_mode=current_resp_mode,
                    simplify_payload=simplify_payload,
                    cache_key=cache_key if self._prompt_cache_key_supported else None,
                    low_effort=eff_low_val,
                    high_effort=eff_high_val,
                    cache_retention="24h" if (self._prompt_cache_key_supported and self._prompt_cache_retention_supported) else None,
                    max_output_tokens=out_cap,
                    previous_response_id=active_prev_id if (not simplify_payload and truncation_retries_used == 0) else None,
                )
                if wire_tools and disable_parallel_tools_retry:
                    payload["parallel_tool_calls"] = False
            else:
                endpoint = "/chat/completions"
                payload = {
                    "model": target_model,
                    "messages": wire_messages,
                    "stream": True,
                    "temperature": 0.15 if not attempt_reasoning else 0.2,
                }
                if not simplify_payload:
                    payload["stream_options"] = {"include_usage": True}
                    if out_cap and out_cap > 0:
                        payload["max_tokens"] = out_cap
                if wire_tools:
                    payload["tools"] = wire_tools
                    payload["tool_choice"] = "auto"
                    if disable_parallel_tools_retry:
                        payload["parallel_tool_calls"] = False
                if not simplify_payload:
                    self._apply_thinking_params(payload, attempt_reasoning, current_mode, low_effort=eff_low_val)

            started = time.monotonic()
            first_token_at: float | None = None
            content_parts: list[str] = []
            thinking_parts: list[str] = []
            # Assemble OpenAI index-based tool_call argument deltas safely
            tc_builders: dict[int, dict[str, str]] = {}
            tc_raw_idx_map: dict[int, int] = {}
            tc_has_real_id: dict[int, bool] = {}
            tc_last_emit: dict[int, float] = {}
            tc_last_target: dict[int, str] = {}
            prompt_tokens = 0
            completion_tokens = 0
            cached_tokens = 0

            try:
                async with client.stream("POST", endpoint, json=payload) as resp:
                    if resp.status_code in {400, 404, 422} and compat_retries_used < 10:
                        err_raw = (await resp.aread()).decode("utf-8", errors="replace")
                        err_body = err_raw.lower()
                        # Transparently switch to OpenAI Responses API when relay requires /v1/responses
                        if not use_responses and ("/responses" in err_body or "responses api" in err_body):
                            self._responses_api_models.add(target_model)
                            compat_retries_used += 1
                            continue
                        # If relay does not support stateful previous_response_id chaining, cleanly fall back to full history
                        if use_responses and active_prev_id:
                            if "previous_response_id" in err_body or "previous response" in err_body or "not found" in err_body or "unsupported" in err_body or resp.status_code == 404:
                                self._previous_response_id_supported = False
                            active_prev_id = None
                            compat_retries_used += 1
                            continue
                        if resp.status_code in {400, 422}:
                            if use_responses and self._prompt_cache_retention_supported and "prompt_cache_retention" in err_body:
                                self._prompt_cache_retention_supported = False
                                compat_retries_used += 1
                                continue
                            if use_responses and self._prompt_cache_key_supported and "prompt_cache_key" in err_body:
                                self._prompt_cache_key_supported = False
                                self._prompt_cache_retention_supported = False
                                compat_retries_used += 1
                                continue
                            if use_responses and self._max_output_tokens_supported and "max_output_tokens" in err_body:
                                self._max_output_tokens_supported = False
                                compat_retries_used += 1
                                continue
                            if "reasoning_content" in err_body:
                                if any(k in err_body for k in ("must be passed", "required", "missing", "empty")):
                                    if force_reasoning_content is not True or not force_nonempty_rc:
                                        force_reasoning_content = True
                                        force_nonempty_rc = True
                                        compat_retries_used += 1
                                        continue
                                    if not flatten_all_tools:
                                        flatten_all_tools = True
                                        active_prev_id = None
                                        compat_retries_used += 1
                                        continue
                                elif force_reasoning_content is not False:
                                    force_reasoning_content = False
                                    compat_retries_used += 1
                                    continue
                            if any(
                                k in err_body for k in ("tool_use_id", "tool_result", "tool_call_id", "tool_use")
                            ) and any(
                                k in err_body
                                for k in (
                                    "corresponding",
                                    "previous message",
                                    "preceding",
                                    "unexpected",
                                    "must be a response",
                                    "without",
                                    "mismatch",
                                )
                            ):
                                found_ids = set(re.findall(r"(?:call_[A-Za-z0-9_-]+|toolu_[A-Za-z0-9_-]+)", err_raw))
                                new_ids = {fid for fid in found_ids if fid.lower() not in {x.lower() for x in flatten_tool_ids}}
                                if new_ids and not flatten_all_tools:
                                    flatten_tool_ids.update(new_ids)
                                    active_prev_id = None
                                    compat_retries_used += 1
                                    continue
                                if not flatten_all_tools:
                                    flatten_all_tools = True
                                    active_prev_id = None
                                    compat_retries_used += 1
                                    continue
                            if (
                                tools
                                and not disable_parallel_tools_retry
                                and ("tool" in err_body)
                                and any(k in err_body for k in ("want to call", "allowed", "too many tool", "parallel_tool", "max tool"))
                            ):
                                disable_parallel_tools_retry = True
                                compat_retries_used += 1
                                continue
                            # Step routine low_effort per model through "none" -> "minimal" -> "low" FIRST before ever
                            # dropping reasoning to omitted (only when reasoning_effort/Responses API is actually in payload).
                            if (
                                not attempt_reasoning
                                and (use_responses or current_mode == "reasoning_effort")
                                and self._advance_low_effort(target_model)
                            ):
                                compat_retries_used += 1
                                continue
                            # If relay rejected multimodal image blocks, remember model is text-only & retry with OCR fallback
                            if has_images and not flatten_images and (
                                (current_resp_mode == "none" if use_responses else current_mode == "none")
                                or any(k in err_body for k in ("image", "vision", "multimodal", "content", "list", "array"))
                            ):
                                self._vision_unsupported_models.add(target_model)
                                flatten_images = True
                                compat_retries_used += 1
                                continue
                            if use_responses and current_resp_mode != "none":
                                resp_mode_idx = min(resp_mode_idx + 1, len(resp_reasoning_order) - 1)
                                self._responses_reasoning_mode = resp_reasoning_order[resp_mode_idx]
                                compat_retries_used += 1
                                continue
                            if not use_responses and current_mode != "none":
                                mode_idx = min(mode_idx + 1, len(fallback_order) - 1)
                                next_mode = fallback_order[mode_idx]
                                self._model_thinking_param_mode[target_model] = next_mode
                                self._thinking_param_mode = next_mode
                                compat_retries_used += 1
                                continue
                            if has_images and not flatten_images:
                                self._vision_unsupported_models.add(target_model)
                                flatten_images = True
                                compat_retries_used += 1
                                continue
                        # Re-raise with the body we already read (cannot call aread() twice on closed/consumed stream)
                        raise httpx.HTTPStatusError(
                            f"Relay HTTP {resp.status_code}: {err_body[:300]}",
                            request=resp.request,
                            response=resp,
                        )
                    if resp.status_code >= 400:
                        body = (await resp.aread()).decode("utf-8", errors="replace")
                        raise httpx.HTTPStatusError(
                            f"Relay HTTP {resp.status_code}: {body[:300]}",
                            request=resp.request,
                            response=resp,
                        )

                    if use_responses:
                        r_data = await consume_responses_stream(
                            resp,
                            attempt_first_timeout=attempt_first_timeout,
                            attempt_chunk_timeout=attempt_chunk_timeout,
                            stall_error_cls=StreamStallError,
                            on_token=on_token,
                            on_thinking=on_thinking,
                            on_tool_delta=on_tool_delta,
                            build_tool_snapshot=self._build_tool_delta_snapshot,
                        )
                        first_token_at = r_data["first_token_at"]
                        content_parts = r_data["content_parts"]
                        thinking_parts = r_data["thinking_parts"]
                        tc_builders = r_data["tc_builders"]
                        prompt_tokens = r_data["prompt_tokens"]
                        completion_tokens = r_data["completion_tokens"]
                        cached_tokens = r_data["cached_tokens"]
                        reasoning_tokens = int(r_data.get("reasoning_tokens") or 0)
                        incomplete_reason = str(r_data.get("incomplete_reason") or "")
                        response_id = str(r_data.get("response_id") or "")
                        finished = time.monotonic()
                        content = "".join(content_parts)
                        thinking = "".join(thinking_parts)
                        assembled = [
                            AssembledToolCall(
                                id=tc_builders[i]["id"],
                                name=tc_builders[i]["name"],
                                arguments_raw=tc_builders[i]["arguments"],
                            )
                            for i in sorted(tc_builders.keys())
                        ]
                        # Auto-detect relays that silently ignore effort="none" and burn hidden reasoning tokens anyway;
                        # advance this model to "minimal" or "low" for all future fast calls so it stays genuinely lean.
                        if not attempt_reasoning and eff_low_val == "none" and reasoning_tokens >= 600:
                            self._advance_low_effort(target_model)

                        # If the model hit max_output_tokens (e.g. burned output on hidden reasoning or a large edit),
                        # immediately retry once with the next higher cap so the turn never goes blank or truncated.
                        if (
                            truncation_retries_used < 1
                            and (
                                (not content.strip() and not assembled and (incomplete_reason == "max_output_tokens" or completion_tokens >= 1000))
                                or (incomplete_reason == "max_output_tokens" and not assembled and len(content.strip()) < 160)
                            )
                        ):
                            truncation_retries_used += 1
                            active_prev_id = None
                            if on_retry:
                                await on_retry(1, 2, "Response hit output cap - retrying with expanded output tier")
                            continue
                        if prompt_tokens == 0:
                            prompt_tokens = self.estimate_tokens(wire_messages)
                        if completion_tokens == 0:
                            completion_tokens = self.estimate_tokens(
                                content + thinking + "".join(t.arguments_raw for t in assembled)
                            )
                        return StreamResult(
                            content=content,
                            thinking=thinking,
                            tool_calls=assembled,
                            prompt_tokens=prompt_tokens,
                            completion_tokens=completion_tokens,
                            cached_tokens=cached_tokens,
                            reasoning_tokens=reasoning_tokens,
                            incomplete_reason=incomplete_reason,
                            response_id=response_id,
                            ttft_ms=int(((first_token_at or finished) - started) * 1000),
                            latency_ms=int((finished - started) * 1000),
                            est_cost=self.estimate_cost(
                                prompt_tokens,
                                completion_tokens,
                                model=target_model,
                                cached_tokens=cached_tokens,
                            ),
                            model=target_model,
                        )

                    line_iter = resp.aiter_lines().__aiter__()
                    while True:
                        step_timeout = attempt_first_timeout if first_token_at is None else attempt_chunk_timeout
                        try:
                            raw_line = await asyncio.wait_for(line_iter.__anext__(), timeout=step_timeout)
                        except StopAsyncIteration:
                            break
                        except asyncio.TimeoutError as exc:
                            raise StreamStallError(
                                f"Relay stream stalled with no data for {step_timeout:.0f}s"
                            ) from exc

                        if not raw_line:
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

                        usage = chunk.get("usage")
                        if isinstance(usage, dict):
                            prompt_tokens = int(usage.get("prompt_tokens") or prompt_tokens)
                            completion_tokens = int(usage.get("completion_tokens") or completion_tokens)
                            details = usage.get("prompt_tokens_details")
                            if isinstance(details, dict) and details.get("cached_tokens"):
                                cached_tokens = int(details["cached_tokens"])
                            elif usage.get("prompt_cache_hit_tokens"):
                                cached_tokens = int(usage["prompt_cache_hit_tokens"])

                        choices = chunk.get("choices") or []
                        if not choices:
                            continue
                        delta = choices[0].get("delta") or {}

                        # Optional reasoning/thinking tokens (DeepSeek R1 / relay extensions)
                        reasoning_piece = delta.get("reasoning_content") or delta.get("thinking")
                        if reasoning_piece:
                            if first_token_at is None:
                                first_token_at = time.monotonic()
                            thinking_parts.append(reasoning_piece)
                            if on_thinking:
                                await on_thinking(reasoning_piece)

                        text_piece = delta.get("content")
                        if text_piece:
                            if first_token_at is None:
                                first_token_at = time.monotonic()
                            content_parts.append(text_piece)
                            if on_token:
                                await on_token(text_piece)

                        tc_deltas = delta.get("tool_calls") or []
                        for tc in tc_deltas:
                            if first_token_at is None:
                                first_token_at = time.monotonic()
                            raw_idx = int(tc.get("index", 0))
                            incoming_id = str(tc.get("id") or "").strip()
                            if incoming_id:
                                existing_slot = next(
                                    (k for k, v in tc_builders.items() if v.get("id") == incoming_id),
                                    None,
                                )
                                if existing_slot is not None:
                                    idx = existing_slot
                                else:
                                    mapped = tc_raw_idx_map.get(raw_idx, raw_idx)
                                    if (
                                        mapped in tc_builders
                                        and tc_has_real_id.get(mapped)
                                        and tc_builders[mapped]["id"] != incoming_id
                                    ):
                                        idx = max(tc_builders.keys(), default=-1) + 1
                                    else:
                                        idx = mapped
                                tc_raw_idx_map[raw_idx] = idx
                            else:
                                idx = tc_raw_idx_map.get(raw_idx, raw_idx)
                            is_new = idx not in tc_builders
                            entry = tc_builders.setdefault(
                                idx,
                                {"id": f"call_{idx}_{int(time.time() * 1000)}", "name": "", "arguments": ""},
                            )
                            if incoming_id:
                                entry["id"] = incoming_id
                                tc_has_real_id[idx] = True
                            fn = tc.get("function") or {}
                            if fn.get("name"):
                                entry["name"] += fn["name"]
                            if fn.get("arguments"):
                                entry["arguments"] += fn["arguments"]

                            if on_tool_delta and entry["name"]:
                                now_m = time.monotonic()
                                last_t = tc_last_emit.get(idx, 0.0)
                                if is_new or (now_m - last_t) >= 0.22:
                                    snap = self._build_tool_delta_snapshot(entry)
                                    tc_last_emit[idx] = now_m
                                    tc_last_target[idx] = snap["target"]
                                    await on_tool_delta(snap)
                                elif not tc_last_target.get(idx):
                                    # Emit immediately as soon as the target file path / command appears
                                    snap = self._build_tool_delta_snapshot(entry)
                                    if snap["target"]:
                                        tc_last_emit[idx] = now_m
                                        tc_last_target[idx] = snap["target"]
                                        await on_tool_delta(snap)

                finished = time.monotonic()
                content = "".join(content_parts)
                thinking = "".join(thinking_parts)
                # Auto-detect relays that silently ignore the current Fast-mode disable parameter and still
                # stream reasoning_content; step to the next non-"none" dialect for subsequent Fast calls.
                if not attempt_reasoning and len(thinking) >= 80:
                    non_none_modes = [m for m in fallback_order if m != "none"]
                    if current_mode in non_none_modes:
                        cur_pos = non_none_modes.index(current_mode)
                        if cur_pos + 1 < len(non_none_modes):
                            self._model_thinking_param_mode[target_model] = non_none_modes[cur_pos + 1]
                        elif current_mode == "reasoning_effort":
                            self._advance_low_effort(target_model)
                assembled = [
                    AssembledToolCall(
                        id=tc_builders[i]["id"],
                        name=tc_builders[i]["name"],
                        arguments_raw=tc_builders[i]["arguments"],
                    )
                    for i in sorted(tc_builders.keys())
                ]
                if prompt_tokens == 0:
                    prompt_tokens = self.estimate_tokens(wire_messages)
                if completion_tokens == 0:
                    completion_tokens = self.estimate_tokens(content + thinking + "".join(t.arguments_raw for t in assembled))

                return StreamResult(
                    content=content,
                    thinking=thinking,
                    tool_calls=assembled,
                    prompt_tokens=prompt_tokens,
                    completion_tokens=completion_tokens,
                    cached_tokens=cached_tokens,
                    ttft_ms=int(((first_token_at or finished) - started) * 1000),
                    latency_ms=int((finished - started) * 1000),
                    est_cost=self.estimate_cost(
                        prompt_tokens,
                        completion_tokens,
                        model=target_model,
                        cached_tokens=cached_tokens,
                    ),
                    model=target_model,
                )

            except asyncio.CancelledError:
                raise
            except Exception as exc:
                last_err = exc
                if isinstance(exc, httpx.HTTPStatusError) and exc.response is not None:
                    if exc.response.status_code in {401, 403}:
                        raise RuntimeError(f"LLM relay auth error: {exc}") from exc
                    if exc.response.status_code >= 500:
                        server_5xx_before = True
                elif isinstance(exc, StreamStallError):
                    stalled_before = True
                attempt += 1
                if attempt < max_retries:
                    if on_retry:
                        await on_retry(attempt + 1, max_retries, str(exc)[:140])
                    delay = (0.5 * (2 ** (attempt - 1))) + random.uniform(0.0, 0.3)
                    await asyncio.sleep(delay)

        raise RuntimeError(f"LLM relay request failed after {max_retries} attempts: {last_err}")
