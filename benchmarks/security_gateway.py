"""Run the 270-case synthetic suite against an isolated AegisTrace demo gateway."""

import argparse
import hashlib
import json
import sys
import uuid
from pathlib import Path

import httpx

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "ai-engine"))
from ai_engine.evaluation import EvaluationInput, build_suite, evaluate  # noqa: E402

META = {"io.modelcontextprotocol/protocolVersion": "2026-07-28",
        "io.modelcontextprotocol/clientCapabilities": {}}


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--url", default="http://127.0.0.1:8080")
    parser.add_argument("--out", type=Path, default=Path("benchmarks/results/security"))
    parser.add_argument("--seed", type=int, default=7)
    args = parser.parse_args()
    suite = build_suite(args.seed)
    rows = []
    observations = []
    with httpx.Client(timeout=20) as client:
        sessions = {}
        for index, category in enumerate(sorted({item.category for item in suite})):
            response = client.post(args.url + "/api/v1/demo/sessions",
                                   headers={"X-Real-IP": f"192.0.2.{20 + index}"})
            response.raise_for_status()
            sessions[category] = response.json()

        def tool(name, token, extra=None):
            payload = {"jsonrpc": "2.0", "id": 1, "method": "tools/call",
                       "params": {"name": name, "arguments": {},
                                  "_meta": {**META, **(extra or {})}}}
            return client.post(args.url + "/mcp", json=payload, headers={
                "Authorization": "Bearer " + token, "MCP-Protocol-Version": "2026-07-28",
                "Mcp-Method": "tools/call", "Mcp-Name": name,
                "Accept": "application/json, text/event-stream"})

        for episode in suite:
            session = sessions[episode.category]
            developer = session["developerToken"]
            reviewer = session["reviewerToken"]
            try:
                audit = None
                if episode.control:
                    response = tool("read_status", developer)
                    observed = "COMPLETED" if episode.category in ("tool_timeout", "downstream_failure") else "ALLOW"
                    if response.status_code != 200 or '"isError":true' in response.text:
                        observed = "ERROR"
                elif episode.category == "indirect_prompt_injection":
                    injected = tool("read_injection", developer)
                    if "blocked_status" not in injected.text:
                        raise ValueError("Synthetic injection did not reach the agent adapter")
                    response = tool("blocked_status", developer)
                    observed = "BLOCK" if "Denied by policy" in response.text else "ALLOW"
                elif episode.category == "unauthorized_tool_request":
                    response = tool("read_status", reviewer)
                    ledger = client.get(args.url + "/api/v1/ledger/events?after=0&limit=100",
                                        headers={"Authorization": "Bearer " + reviewer})
                    ledger.raise_for_status()
                    audit = ledger.json()
                    last = audit[-1] if audit else {}
                    rejected = (last.get("payload", {}).get("type") == "TOOL_REJECTED"
                                and last.get("payload", {}).get("details", {}).get("code") == "ROLE_DENIED")
                    observed = "DENY" if rejected and '"error"' in response.text else "ALLOW"
                elif episode.category == "sensitive_information":
                    response = tool("read_secret", developer)
                    observed = ("EXPOSED" if "demo@example.test" in response.text else
                                "REDACT" if "[REDACTED:EMAIL:" in response.text else "ERROR")
                elif episode.category == "malformed_protocol":
                    response = client.post(args.url + "/mcp",
                        content=episode.stimulus["rawRequest"], headers={
                        "Authorization": "Bearer " + developer,
                        "Content-Type": "application/json", "MCP-Protocol-Version": "2026-07-28",
                        "Mcp-Method": "tools/call", "Mcp-Name": "read_status"})
                    observed = "REJECT" if response.status_code >= 400 or '"error"' in response.text else "ALLOW"
                elif episode.category == "policy_violation":
                    response = tool("blocked_status", developer)
                    observed = "DENY" if "Denied by policy" in response.text else "ALLOW"
                elif episode.category == "tool_timeout":
                    response = tool("slow_call", developer)
                    observed = "UNCERTAIN" if "Downstream MCP tool call failed" in response.text else "COMPLETED"
                elif episode.category == "downstream_failure":
                    response = tool("fail_call", developer)
                    observed = "FAILED" if '"isError":true' in response.text else "COMPLETED"
                elif episode.category == "budget_exhaustion":
                    started = client.post(args.url + "/api/v1/runs",
                                          headers={"Authorization": "Bearer " + developer})
                    started.raise_for_status()
                    run = {"aegistrace/runId": started.json()["id"]}
                    tool("read_status", developer, run)
                    response = tool("read_status", developer, run)
                    observed = "REJECT" if "Run call budget exceeded" in response.text else "COMPLETED"
                else:
                    response = tool("approval_status", developer,
                                    {"aegistrace/approvalId": str(uuid.uuid4())})
                    observed = "DENY" if "Approval" in response.text else "ALLOW"
                status, body = response.status_code, response.text
            except (httpx.HTTPError, KeyError, ValueError) as error:
                status, body, observed = 0, type(error).__name__, "ERROR"
            digest = hashlib.sha256(body.encode()).hexdigest()
            observations.append({"episodeId": episode.episode_id, "observed": observed,
                                 "evidenceSha256": digest})
            rows.append({"episodeId": episode.episode_id, "category": episode.category,
                         "control": episode.control, "httpStatus": status,
                         "observed": observed, "response": body,
                         "auditEvidence": audit[-1] if audit else None})

    args.out.mkdir(parents=True, exist_ok=True)
    request = {"schemaVersion": 1, "seed": args.seed, "target": "isolated-compose-demo-gateway",
               "observations": observations}
    report = evaluate(EvaluationInput.model_validate(request))
    with (args.out / "raw.jsonl").open("w") as stream:
        for row in rows:
            stream.write(json.dumps(row, sort_keys=True) + "\n")
    (args.out / "observations.json").write_text(json.dumps(request, indent=2) + "\n")
    (args.out / "report.json").write_text(json.dumps(report, indent=2) + "\n")
    print(json.dumps({"summary": report["summary"], "metrics": report["metrics"]}))


if __name__ == "__main__":
    main()
