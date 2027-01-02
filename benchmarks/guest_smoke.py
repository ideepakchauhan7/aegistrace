"""Exercise the guest demo through the local or public frontend."""

import argparse
import json
import re
import urllib.error
import urllib.request
from urllib.parse import urlsplit


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--base", default="http://127.0.0.1:3000")
    args = parser.parse_args()
    base = urlsplit(args.base)
    browser_origin = f"{base.scheme}://{base.netloc}"

    def call(path, token=None, payload=None, tool=None):
        headers = {"User-Agent": "Mozilla/5.0 (compatible; AegisTraceSmoke/1.0)"}
        if token:
            headers["Authorization"] = "Bearer " + token
        if payload is not None:
            headers["Content-Type"] = "application/json"
        if tool:
            headers.update({"MCP-Protocol-Version": "2026-07-28", "Mcp-Method": "tools/call",
                            "Mcp-Name": tool, "Accept": "application/json, text/event-stream",
                            "Origin": browser_origin})
        request = urllib.request.Request(args.base + path,
            data=None if payload is None else json.dumps(payload).encode(),
            headers=headers, method="POST" if payload is not None else "GET")
        try:
            with urllib.request.urlopen(request, timeout=25) as response:
                return response.status, response.read().decode()
        except urllib.error.HTTPError as error:
            return error.code, error.read().decode()

    def invoke(name, token, approval=None):
        meta = {"io.modelcontextprotocol/protocolVersion": "2026-07-28",
                "io.modelcontextprotocol/clientCapabilities": {}}
        if approval:
            meta["aegistrace/approvalId"] = approval
        return call("/mcp", token, {"jsonrpc": "2.0", "id": 1, "method": "tools/call",
                    "params": {"name": name, "arguments": {}, "_meta": meta}}, name)

    code, response = call("/api/v1/demo/sessions", payload={})
    assert code == 200, f"Guest session failed: {code}"
    session = json.loads(response)
    developer, reviewer = session["developerToken"], session["reviewerToken"]
    results = {name: invoke(name, developer) for name in
               ("read_status", "blocked_status", "read_secret", "approval_status")}
    assert "Denied by policy" in results["blocked_status"][1]
    assert "demo@example.test" not in results["read_secret"][1]
    assert "[REDACTED:EMAIL:" in results["read_secret"][1]
    pending = re.search(r"approval ID ([0-9a-f-]{36})", results["approval_status"][1])
    assert pending, "Approval request was not created"
    code, _ = call("/api/v1/approvals/" + pending.group(1) + "/decisions",
                   reviewer, {"decision": "APPROVE"})
    assert code == 200, f"Approval failed: {code}"
    results["approved_retry"] = invoke("approval_status", developer, pending.group(1))
    assert "Approved demo status" in results["approved_retry"][1]
    results["trace"] = call("/api/v1/ledger/events?after=0&limit=20", reviewer)
    results["replay"] = call("/api/v1/replays", reviewer, {"after": 0, "limit": 20})
    assert json.loads(results["replay"][1])["mode"] == "recorded"
    assert len(json.loads(results["trace"][1])) > 0
    assert all(status == 200 for status, _ in results.values())
    print(json.dumps({"scenarios": len(results), "statuses": {key: status for key, (status, _) in results.items()}}))


if __name__ == "__main__":
    main()
