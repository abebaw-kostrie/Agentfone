"""Phase 1 standalone terminal CLI for Envo AgentGpt — verifies streaming, native/prompt tool modes, persistent shell, approvals, and sandbox directly on RDP."""

from __future__ import annotations

import asyncio
import sys

from envo.agent import AgentSessionRuntime, ApprovalDecision, PlanDecision
from envo.config import Settings
from envo.llm_client import LLMClient
from envo.storage import Storage


async def _terminal_approval(payload: dict) -> ApprovalDecision:
    print(f"\n[APPROVAL REQUIRED | RISK={payload['risk']}] Tool: {payload['tool']}")
    print(f"Args: {payload['args']}")
    if payload.get("diff_preview"):
        print("--- Diff Preview ---")
        print(payload["diff_preview"])
        print("--------------------")
    loop = asyncio.get_running_loop()
    choice = await loop.run_in_executor(
        None,
        input,
        "[a]pprove / [d]eny / [s]ession allow / [p]attern allow > ",
    )
    c = choice.strip().lower()
    if c.startswith("a"):
        return ApprovalDecision("approve")
    if c.startswith("s"):
        return ApprovalDecision("allow_session")
    if c.startswith("p"):
        return ApprovalDecision("allow_pattern", payload.get("suggested_pattern"))
    return ApprovalDecision("deny")


async def _terminal_plan(payload: dict) -> PlanDecision:
    print(f"\n=== PROPOSED PLAN: {payload['title']} ===")
    if payload.get("summary"):
        print(payload["summary"])
    for idx, step in enumerate(payload.get("steps", []), 1):
        print(f"  {idx}. {step}")
    loop = asyncio.get_running_loop()
    choice = await loop.run_in_executor(None, input, "[a]pprove / [e]dit / [r]eject > ")
    c = choice.strip().lower()
    if c.startswith("a"):
        return PlanDecision("approve")
    if c.startswith("e"):
        fb = await loop.run_in_executor(None, input, "Plan edit feedback > ")
        return PlanDecision("edit", fb)
    return PlanDecision("reject")


async def main() -> None:
    settings = Settings()
    storage = Storage(settings.db_path)
    await storage.init()
    llm = LLMClient(settings)
    models = await llm.discover_models()
    print(f"Agentfone Terminal CLI | Workspace: {settings.workspace_path}")
    print(f"Relay: {settings.llm_base_url} | Model: {llm.fast_model()} | Tool mode: {settings.envo_tool_mode}")
    if models:
        print(f"Discovered {len(models)} models on relay.")

    sess = await storage.create_session(title="Terminal CLI", model=llm.fast_model(), permission_mode=settings.envo_permission_mode)

    async def _emit(event_type: str, payload: dict) -> None:
        if event_type == "token":
            sys.stdout.write(payload.get("text", ""))
            sys.stdout.flush()
        elif event_type == "thinking":
            sys.stdout.write(f"\033[90m{payload.get('text', '')}\033[0m")
            sys.stdout.flush()
        elif event_type == "tool_call":
            print(f"\n-> tool_call: {payload['name']}({payload['args']})")
        elif event_type == "tool_result":
            print(f"<- tool_result [{payload['status']} | {payload['duration_ms']}ms]: {str(payload['output'])[:300]}")
        elif event_type == "usage":
            print(
                f"\n[usage: {payload['prompt_tokens']}p+{payload['completion_tokens']}c | "
                f"TTFT {payload['ttft_ms']}ms | {payload['latency_ms']}ms | ${payload['est_cost']:.5f} | ctx {payload['context_percent']}%]"
            )
        elif event_type == "error":
            print(f"\n[ERROR] {payload.get('message')}")
        elif event_type == "done":
            print()

    runtime = AgentSessionRuntime(
        session_id=sess["id"],
        workspace_root=settings.workspace_path,
        settings=settings,
        storage=storage,
        llm=llm,
        emit_event=_emit,
        terminal_approval_handler=_terminal_approval,
        terminal_plan_handler=_terminal_plan,
    )

    loop = asyncio.get_running_loop()
    try:
        while True:
            try:
                user_text = await loop.run_in_executor(None, input, "\nenvo> ")
            except (EOFError, KeyboardInterrupt):
                break
            if user_text.strip().lower() in {"exit", "quit"}:
                break
            await runtime.handle_user_input(user_text)
    finally:
        await runtime.close()
        await llm.close()
        await storage.close()


if __name__ == "__main__":
    asyncio.run(main())
