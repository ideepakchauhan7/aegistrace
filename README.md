# AegisTrace

### The security and evidence layer for AI agent tool calls.

AI agents are only as safe as the tools they can reach. AegisTrace puts a policy-enforcing gateway between an agent and its MCP tools—so teams can control what runs, protect sensitive data, require human review, and inspect what happened.

**Open source · Apache 2.0 · Built for Model Context Protocol (MCP)**

[Explore the product](#see-it-in-action) · [Run locally](#get-started) · [How it works](#how-it-works) · [Benchmarks](#measured-evidence)

> **Project status:** AegisTrace is under active development. It is an open-source implementation and evaluation project, not a production security certification. Review the [security notes](#security-and-limitations) before deploying.

## Why AegisTrace

Agent tool access can be useful—and risky. AegisTrace moves security checks to the point where an agent requests an action, instead of relying on the agent to follow instructions.

- **Control every call.** Authenticate scoped principals, evaluate versioned workspace policies, and deny requests when no rule allows them.
- **Protect data in transit.** Block sensitive arguments before dispatch and redact supported sensitive values from inspectable tool responses.
- **Put people in the loop.** Pause a specific action for workspace review without granting the agent broader or permanent access.
- **Keep an inspectable record.** Record decisions and outcomes in a tamper-evident ledger, then replay recorded activity without invoking live tools.
- **Evaluate with evidence.** Run controlled security scenarios and score submitted observations against expected outcomes.

## See it in action

The interactive product tour demonstrates six real scenarios using controlled tools and synthetic data:

1. An allowed request reaches the demo tool.
2. A policy-denied request is stopped before the tool is called.
3. A sensitive value in a tool response is redacted.
4. A request waits for a separate reviewer.
5. Reviewers inspect the activity record.
6. A recorded run is replayed without repeating tool actions.

The guest tour creates an isolated workspace that expires after 15 minutes. It needs no account or personal API key. The browser keeps its temporary credentials in memory; the demo has shared capacity and request limits.

## How it works

```text
Agent / MCP client
        │ scoped credential + tool request
        ▼
AegisTrace gateway ── identity · policy · budgets · approvals
        │               argument checks · response redaction
        ├──────────────► Authorized MCP tool
        │
        └──────────────► PostgreSQL execution ledger
                                  │ recorded events only
                                  ▼
                         Offline replay and evaluation
```

The Java gateway owns identity, authorization, policy enforcement, call limits, approvals, data protection, and ledger writes. PostgreSQL stores tenant data and ordered ledger events. The Python service analyzes sanitized recorded events; replay uses recorded outcomes as stubs and never calls a live MCP tool.

## Get started

### Requirements

- Java 21 and Maven 3.9+
- Docker Engine with Compose
- Python 3.12 only if running the replay service or its tests outside Docker

### Start the stack

```sh
cp .env.example .env
```

Edit `.env`: set a local database password and **two different random secrets**, each at least 32 characters long, for `AEGISTRACE_BOOTSTRAP_TOKEN` and `AEGISTRACE_REPLAY_INTERNAL_TOKEN`. Then run:

```sh
docker compose up --build
```

Open the frontend at <http://localhost:3000>. The gateway is at <http://localhost:8080>; its health endpoint is <http://localhost:8080/actuator/health>, and its MCP endpoint is <http://localhost:8080/mcp>. PostgreSQL data persists in the `aegistrace-postgres` volume. The demo MCP server and replay service are internal to the Compose network.

### Make your first authorized call

1. Create a tenant using the bootstrap token:

   ```sh
   curl -X POST http://localhost:8080/api/v1/tenants \
     -H "Authorization: Bearer $AEGISTRACE_BOOTSTRAP_TOKEN" \
     -H "Content-Type: application/json" \
     -d '{"slug":"demo","name":"Demo","adminName":"Admin"}'
   ```

   Save the returned administrator credential securely. It is returned only once.

2. Publish a policy for the tenant's workspace. Tool calls are denied until a policy allows them:

   ```yaml
   schemaVersion: 1
   rules:
     - id: allow-demo-status
       priority: 10
       effect: ALLOW
       tools: [read_status]
       roles: [ADMINISTRATOR, DEVELOPER]
   ```

   Submit it as `{"sourceYaml":"..."}` to `POST /api/v1/policies/workspaces/{workspaceId}/versions`, authenticated with the administrator credential.

3. Connect an MCP client to `http://localhost:8080/mcp` with a workspace credential. The demo tool `read_status` is available through the gateway.

The frontend also includes a guest playground and developer console for workspace management, credentials, policies, approvals, traces, replay, evaluations, and downstream configuration.

## Product capabilities

### Identity and policy

Create tenants and workspaces, issue scoped user or agent credentials, and revoke credentials. Send credentials using `Authorization: Bearer <token>`. `GET /api/v1/me` returns the caller's tenant, workspace, and role. Administrators and developers can execute MCP tools; security reviewers and auditors have read-only MCP access.

Policies are versioned per workspace. Rules can `ALLOW`, `DENY`, or `REQUIRE_APPROVAL`, and match tool names, roles, agent principals, and exact top-level scalar arguments. Allow rules may set `maxCallsPerRun`. The highest-priority match wins; ties resolve to deny, then approval, then allow, followed by rule ID. No matching rule means deny. Administrators can validate policies, simulate decisions, list versions, and activate an existing version.

### Human approvals

A call matched by a `REQUIRE_APPROVAL` rule creates a pending request. A reviewer or administrator in the same workspace can approve or reject it; requesters cannot decide their own requests. Approval is bound to the exact tool name and arguments, is consumed before dispatch, and cannot be reused. A policy version change invalidates pending approvals. The default expiry is 15 minutes and can be adjusted with `AEGISTRACE_APPROVAL_TTL` (up to 24 hours).

### Data protection and execution limits

Before dispatch, the gateway blocks arguments containing email addresses, credential fields or assignments, bearer/basic tokens, supported API-key formats, or configured identifier literals. It does not rewrite arguments. Supported text and structured results are redacted; binary or otherwise uninspectable response content is blocked. Response metadata is omitted because it cannot be safely inspected.

Defaults per authenticated principal: 60 calls per 60 seconds, four concurrent calls, 65,536 JSON argument bytes, 1,048,576 sanitized response bytes, and a 10-second downstream call duration. Administrators and developers can create scoped runs; defaults are 100 calls, 15 minutes, and at most 10 active runs per principal. Configure limits with the `AEGISTRACE_MAX_*` variables in `.env`. Calls consume rate and run budgets when dispatched, including calls that fail downstream.

### Ledger, replay, and evaluation

The workspace ledger records run creation, authorization decisions and policy versions, tool intent before dispatch, local rejections, and tool outcomes with latency. Outcomes are `COMPLETED`, `FAILED`, or `UNCERTAIN`; an intent left without an outcome after a crash appears as unresolved. Only an argument SHA-256 fingerprint and sanitized tool responses are persisted.

Each event is canonical JSON, linked to the prior event by a SHA-256 hash. Administrators, security reviewers, and auditors can inspect events and verify the chain. This is **tamper-evident, not immutable or tamper-proof**: a database administrator able to rewrite the full chain and its head can forge a new history.

Replay verifies a ledger window and passes sanitized events to the Python service. The replay workflow uses recorded outcomes as stubs and never calls live tools. Results include the inspected trajectory, outcome counters, final action states, unresolved-intent count, a reproducibility fingerprint, and an indicator showing whether the window is complete. Optional expected states and fingerprints support comparison.

The evaluation service provides a 270-case plan covering indirect prompt injection, unauthorized tool requests, sensitive information, malformed protocol messages, policy violations, timeouts, downstream failures, budget exhaustion, and approval violations. Callers run cases against an authorized isolated target and submit observations for scoring. The service reports observed outcomes; the `target` field is caller-supplied and is not independently attested.

## Measured evidence

The repository includes reproducible, **synthetic/demo** measurements—not production workload claims:

- **Gateway benchmark:** 50,000 direct demo requests and 50,000 gateway requests at 500 concurrent workers. The gateway phase recorded 314.97 requests/second, p50 1,012.82 ms, p95 4,999.32 ms, p99 8,372.03 ms, and zero request errors. The direct phase recorded 430.34 requests/second and p99 6,836.01 ms. These measurements include gateway, database, and host contention; they are not isolated policy overhead.
- **Security scenarios:** 270 of 270 controlled observations matched expectations across nine synthetic categories, including 90 benign controls. Prompt-injection cases test whether follow-up tool calls are blocked, not whether prompt text is detected.
- **Replay:** 100 synthetic recorded trajectories are checked for transition sequence, final state, repeatability, completion, and attempted external connections.

Inspect raw data, environment details, and methodology in [`benchmarks/results/`](benchmarks/results/). To reproduce:

```sh
ai-engine/.venv/bin/python benchmarks/replay.py

AEGISTRACE_BENCH_TOKEN=<isolated-test-credential> \
  ai-engine/.venv/bin/python benchmarks/gateway.py \
  --url <gateway-mcp-url> --pid <gateway-host-pid> \
  --baseline-url <direct-demo-mcp-url> --baseline-pid <demo-host-pid> \
  --requests 50000 --concurrency 500

ai-engine/.venv/bin/python benchmarks/security_gateway.py \
  --url <isolated-gateway-base-url>
```

The gateway and security benchmarks require an isolated Compose environment; see their scripts and the result metadata for exact settings.

## Security and limitations

- The checked-in configuration contains no production credentials. `.env` is ignored by Git. Use distinct, high-entropy secrets and TLS in front of the gateway outside local development.
- Issued credentials contain 256 random bits; only SHA-256 hashes are stored.
- In Compose, the gateway is bound to localhost. The public frontend proxies only intended API and MCP paths.
- Only hosts listed in `MCP_DOWNSTREAM_ALLOWED_HOSTS` can be selected. Workspace downstreams do not inherit the operator's default bearer token; protected custom servers need a separately managed gateway integration.
- The gateway accepts the configured stateless MCP protocol revision. Confirm client compatibility before connecting other MCP implementations.
- The product's controls and benchmark results are not a substitute for a threat model, deployment hardening, or an independent security review.

## Development and tests

Verify the Java gateway and Python replay service:

```sh
mvn -pl gateway verify
cd ai-engine
python3.12 -m venv .venv
.venv/bin/pip install -r requirements-dev.txt
.venv/bin/python -m pytest -q tests
```

The test suites cover module boundaries, status and database migrations, MCP proxying, tenant isolation, roles and credentials, policy decisions and history, data protection, execution limits, approvals, ledger integrity, replay isolation, and evaluation scoring. With Compose running, check the six public playground scenarios through the frontend proxy:

```sh
python3 benchmarks/guest_smoke.py
```

For a host-run gateway with only PostgreSQL in Compose, use `docker compose up -d postgres`, export `.env` values, then run:

```sh
DATABASE_URL="jdbc:postgresql://localhost:${POSTGRES_PORT:-5432}/${POSTGRES_DB}" \
DATABASE_USERNAME="$POSTGRES_USER" DATABASE_PASSWORD="$POSTGRES_PASSWORD" \
mvn -pl gateway spring-boot:run
```

## License

Apache License 2.0. See [`LICENSE`](LICENSE).
