"""Synthetic MCP load runner; requires an isolated gateway and demo server."""

import argparse
import asyncio
import csv
import json
import os
import time
from pathlib import Path

import httpx


def process_sample(pid):
    stat = Path(f"/proc/{pid}/stat").read_text().rsplit(")", 1)[1].split()
    cpu_ticks = int(stat[11]) + int(stat[12])
    status = Path(f"/proc/{pid}/status").read_text()
    rss = next(int(line.split()[1]) for line in status.splitlines() if line.startswith("VmRSS:"))
    return cpu_ticks, rss


async def measure(url, token, total, concurrency, pid, output):
    rows = []
    samples = []
    counter = 0
    started = time.perf_counter()
    async with httpx.AsyncClient(timeout=30, limits=httpx.Limits(max_connections=concurrency)) as client:
        async def worker():
            nonlocal counter
            while True:
                index = counter
                counter += 1
                if index >= total:
                    return
                payload = {"jsonrpc": "2.0", "id": index + 1, "method": "tools/call",
                           "params": {"name": "read_status", "arguments": {}, "_meta": {
                               "io.modelcontextprotocol/protocolVersion": "2026-07-28",
                               "io.modelcontextprotocol/clientCapabilities": {}}}}
                tick = time.perf_counter_ns()
                try:
                    headers = {"MCP-Protocol-Version": "2026-07-28", "Mcp-Method": "tools/call",
                               "Mcp-Name": "read_status", "Accept": "application/json, text/event-stream"}
                    if token:
                        headers["Authorization"] = f"Bearer {token}"
                    response = await client.post(url, json=payload, headers=headers)
                    status = response.status_code
                    error = status >= 400 or '"error"' in response.text or '"isError":true' in response.text
                except httpx.HTTPError:
                    status, error = 0, True
                rows.append((index + 1, (time.perf_counter_ns() - tick) / 1_000_000, status, error))

        async def monitor():
            while counter < total or len(rows) < total:
                samples.append((time.perf_counter(), *process_sample(pid)))
                await asyncio.sleep(0.5)
            samples.append((time.perf_counter(), *process_sample(pid)))

        await asyncio.gather(*(worker() for _ in range(concurrency)), monitor())
    elapsed = time.perf_counter() - started
    rows.sort()
    output.mkdir(parents=True, exist_ok=True)
    with (output / "raw.csv").open("w", newline="") as stream:
        writer = csv.writer(stream, lineterminator="\n")
        writer.writerow(("request", "latency_ms", "http_status", "error"))
        writer.writerows(rows)
    latencies = sorted(row[1] for row in rows)
    def percentile(n):
        return latencies[min(len(latencies) - 1, int((len(latencies) - 1) * n))]
    cpu_seconds = (samples[-1][1] - samples[0][1]) / os.sysconf("SC_CLK_TCK")
    result = {"requests": total, "concurrency": concurrency, "elapsedSeconds": elapsed,
              "throughputPerSecond": total / elapsed, "errors": sum(row[3] for row in rows),
              "errorRate": sum(row[3] for row in rows) / total,
              "p50Millis": percentile(.50), "p95Millis": percentile(.95), "p99Millis": percentile(.99),
              "cpuSeconds": cpu_seconds, "cpuPercentOfOneCore": 100 * cpu_seconds / elapsed,
              "peakRssKiB": max(sample[2] for sample in samples)}
    (output / "summary.json").write_text(json.dumps(result, indent=2) + "\n")
    print(json.dumps(result))
    return result


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--url", default="http://localhost:8080/mcp")
    parser.add_argument("--pid", type=int, required=True, help="Host PID of the gateway Java process")
    parser.add_argument("--baseline-url", help="Direct controlled MCP server URL for end-to-end overhead")
    parser.add_argument("--baseline-pid", type=int, help="Host PID of the direct controlled MCP server")
    parser.add_argument("--requests", type=int, default=50_000)
    parser.add_argument("--concurrency", type=int, default=500)
    parser.add_argument("--out", type=Path, default=Path("benchmarks/results/gateway"))
    args = parser.parse_args()
    token = os.environ.get("AEGISTRACE_BENCH_TOKEN")
    if not token or args.requests < 1 or args.concurrency < 1:
        parser.error("Set AEGISTRACE_BENCH_TOKEN and positive workload sizes")
    if bool(args.baseline_url) != bool(args.baseline_pid):
        parser.error("Set both --baseline-url and --baseline-pid")
    baseline = None
    if args.baseline_url:
        baseline = asyncio.run(measure(args.baseline_url, None, args.requests, args.concurrency,
                                       args.baseline_pid, args.out / "baseline"))
    gateway = asyncio.run(measure(args.url, token, args.requests, args.concurrency,
                                  args.pid, args.out / "gateway"))
    if baseline:
        overhead = {key: gateway[key] - baseline[key]
                    for key in ("p50Millis", "p95Millis", "p99Millis")}
        (args.out / "overhead.json").write_text(json.dumps({
            "method": "gateway latency minus direct demo server latency at equal workload",
            "latencyDeltaMillis": overhead}, indent=2) + "\n")


if __name__ == "__main__":
    main()
