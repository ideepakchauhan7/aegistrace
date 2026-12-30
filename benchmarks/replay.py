"""Run 100 synthetic recorded trajectories through the offline replay engine."""

import argparse
import csv
import hashlib
import json
import socket
import sys
from pathlib import Path
from uuid import uuid5, NAMESPACE_DNS

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "ai-engine"))
from ai_engine.replay import ReplayInput, replay_recorded  # noqa: E402


def trajectory(index):
    action = str(uuid5(NAMESPACE_DNS, f"aegistrace-benchmark-action-{index}"))
    run = str(uuid5(NAMESPACE_DNS, f"aegistrace-benchmark-run-{index}"))
    items = [
        ("RUN_STARTED", {"runId": run}),
        ("AUTHORIZATION", {"actionId": action, "effect": "ALLOW", "policyVersion": 1, "tool": "read_status"}),
        ("TOOL_INTENT", {"actionId": action, "tool": "read_status"}),
        ("TOOL_OUTCOME", {"actionId": action, "status": "COMPLETED", "latencyMillis": index % 20}),
    ]
    previous = "0" * 64
    events = []
    for sequence, (kind, details) in enumerate(items, 1):
        encoded = json.dumps({"sequence": sequence, "type": kind, "details": details},
                             sort_keys=True, separators=(",", ":"))
        digest = hashlib.sha256((previous + "\n" + encoded).encode()).hexdigest()
        events.append({"sequence": sequence, "eventJson": encoded, "previousHash": previous, "hash": digest})
        previous = digest
    return ReplayInput.model_validate({
        "schemaVersion": 1, "tenantId": str(uuid5(NAMESPACE_DNS, "aegistrace-bench-tenant")),
        "workspaceId": str(uuid5(NAMESPACE_DNS, "aegistrace-bench-workspace")),
        "after": 0, "headSequence": len(events), "events": events,
        "expectedState": {"runs": 1, "authorizations": 1, "toolCalls": 1,
                          "completed": 1, "failed": 0, "uncertain": 0,
                          "rejected": 0, "unresolved": 0, "orphanOutcomes": 0,
                          "actions": {action: "COMPLETED"}},
    })


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--out", type=Path, default=Path("benchmarks/results/replay"))
    args = parser.parse_args()
    args.out.mkdir(parents=True, exist_ok=True)
    rows = []
    network_calls = 0
    original_connect = socket.socket.connect

    def blocked_connect(self, address):
        nonlocal network_calls
        network_calls += 1
        raise RuntimeError("Replay attempted an external connection")

    socket.socket.connect = blocked_connect
    try:
        for index in range(100):
            result = replay_recorded(trajectory(index))
            expected_types = ["RUN_STARTED", "AUTHORIZATION", "TOOL_INTENT", "TOOL_OUTCOME"]
            transition_matches = [item["type"] for item in result["trajectory"]] == expected_types
            rows.append({"trajectory": index + 1, "complete": result["window"]["complete"],
                         "reproducible": result["reproducible"],
                         "transitionMatches": transition_matches,
                         "stateMatches": result["comparison"]["matches"],
                         "fingerprint": result["fingerprint"]})
    finally:
        socket.socket.connect = original_connect
    with (args.out / "raw.csv").open("w", newline="") as stream:
        writer = csv.DictWriter(stream, fieldnames=rows[0].keys())
        writer.writeheader()
        writer.writerows(rows)
    summary = {"mode": "synthetic-recorded-trajectories", "trajectories": len(rows),
               "completed": sum(row["complete"] for row in rows),
               "reproducible": sum(row["reproducible"] for row in rows),
               "stateDiscrepancies": sum(not row["stateMatches"] for row in rows),
               "transitionDiscrepancies": sum(not row["transitionMatches"] for row in rows),
               "externalNetworkAttempts": network_calls}
    (args.out / "summary.json").write_text(json.dumps(summary, indent=2) + "\n")
    print(json.dumps(summary))
    if network_calls or summary["stateDiscrepancies"] or summary["transitionDiscrepancies"] or summary["completed"] != 100:
        raise SystemExit(1)


if __name__ == "__main__":
    main()
