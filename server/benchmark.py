"""TTFT and token throughput benchmark for the configured OpenAI-compatible LLM relay."""

from __future__ import annotations

import asyncio
import statistics

from envo.config import Settings
from envo.llm_client import LLMClient


async def run_benchmark(runs: int = 3) -> None:
    settings = Settings()
    llm = LLMClient(settings)
    try:
        models = await llm.discover_models()
        model = llm.fast_model()
        print(f"Benchmarking relay: {settings.llm_base_url}")
        print(f"Selected model:     {model} (discovered {len(models)} models)")

        ttfts: list[int] = []
        tps_list: list[float] = []
        for i in range(1, runs + 1):
            res = await llm.stream_chat(
                messages=[
                    {"role": "system", "content": "Be concise."},
                    {"role": "user", "content": "Write a 12-line Python function implementing binary search with type hints."},
                ],
                model=model,
            )
            gen_sec = max(0.05, (res.latency_ms - res.ttft_ms) / 1000.0)
            tps = res.completion_tokens / gen_sec
            ttfts.append(res.ttft_ms)
            tps_list.append(tps)
            print(
                f"Run {i}/{runs}: TTFT={res.ttft_ms}ms | Total={res.latency_ms}ms | "
                f"Tokens={res.completion_tokens} | Throughput={tps:.1f} tok/s | Cost=${res.est_cost:.5f}"
            )

        print("\nSummary:")
        print(f"  Median TTFT:       {statistics.median(ttfts):.0f} ms")
        print(f"  Median Throughput: {statistics.median(tps_list):.1f} tok/s")
    finally:
        await llm.close()


if __name__ == "__main__":
    asyncio.run(run_benchmark())
