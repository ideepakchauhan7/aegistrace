# AegisTrace

AegisTrace is an open-source AI agent security gateway and recorded execution replay project. The repository is being built in verified stages; the current increment includes a stateless MCP gateway, a controlled demo MCP server, and an offline Python replay service.

## Stage tracker

- [x] Stage 1 — Repository foundation, modular application, PostgreSQL and Flyway integration
- [x] Stage 2 — MCP protocol handling and controlled downstream proxy
- [x] Stage 3 — Tenant and workspace identity, scoped credentials, and authorization
- [x] Stage 4 — Declarative policy engine and immutable policy versions
- [x] Stage 5 — Sensitive argument blocking and response redaction
- [x] Stage 6 — Rate, concurrency, and execution budgets
- [x] Stage 7 — Scoped human approvals
- [x] Stage 8 — Tamper-evident execution ledger
- [x] Stage 9 — Offline replay of recorded trajectories
- [ ] Stages 10–13 — Evaluation, UI, testing and distribution

## Prerequisites

- Java 21
- Maven 3.9+
- Docker Engine with Compose
- Python 3.12 for running the replay service and its tests outside Docker

## Run locally

Create a local environment file and choose a development-only database password:

```sh
cp .env.example .env
```

Edit `POSTGRES_PASSWORD` and set different random values of at least 32 characters for `AEGISTRACE_BOOTSTRAP_TOKEN` and `AEGISTRACE_REPLAY_INTERNAL_TOKEN` in `.env`, then start the services:

```sh
docker compose up --build
```

The gateway listens on `http://localhost:8080`; the demo MCP server and Python replay service stay on the Compose network and are not published to the host. Check `http://localhost:8080/actuator/health` for dependency health, `http://localhost:8080/api/v1/status` for service metadata, and use `http://localhost:8080/mcp` as the MCP endpoint. The demo server exposes one read-only `read_status` tool through the gateway. PostgreSQL data persists in the `aegistrace-postgres` named volume.

Use the bootstrap bearer token only for `POST /api/v1/tenants`. That request creates a tenant, its default workspace, and an administrator credential returned once. The tenant administrator can create workspaces with `POST /api/v1/workspaces`, issue scoped user or agent credentials with `POST /api/v1/memberships`, list their tenant's workspaces, and revoke credentials with `DELETE /api/v1/credentials/{id}`. `GET /api/v1/me` shows the authenticated tenant, workspace, and role. Administrators and developers may execute MCP tools; security reviewers and auditors have read-only MCP access. Send credentials as `Authorization: Bearer <token>`.

Tool calls are denied until an administrator publishes a policy for the caller's workspace. Submit `{"sourceYaml":"..."}` to `POST /api/v1/policies/workspaces/{workspaceId}/versions` to create and activate a version. A minimal policy for the demo tool is:

```yaml
schemaVersion: 1
rules:
  - id: allow-demo-status
    priority: 10
    effect: ALLOW
    tools: [read_status]
    roles: [ADMINISTRATOR, DEVELOPER]
```

Rules may use `effect: DENY` or `REQUIRE_APPROVAL`, `agents: [<agent-principal-uuid>]`, `argumentEquals: {name: value}` for exact top-level scalar arguments, and `maxCallsPerRun` on an allow rule. The highest priority matching rule wins; ties choose deny, then approval, then allow, followed by rule ID. No match denies. Administrators can validate YAML at `POST /api/v1/policies/validate`, simulate a decision at `POST /api/v1/policies/test`, list versions at `GET /api/v1/policies/workspaces/{workspaceId}/versions`, read a version by appending `/{version}`, and activate an existing version at `POST /api/v1/policies/workspaces/{workspaceId}/activate/{version}`.

For a `REQUIRE_APPROVAL` rule, the first MCP tool call creates a pending request and returns an error containing its approval ID and expiry. Reviewers and administrators in the same workspace can list requests at `GET /api/v1/approvals`, inspect one at `GET /api/v1/approvals/{id}`, and submit `{"decision":"APPROVE"}` or `{"decision":"REJECT"}` to `POST /api/v1/approvals/{id}/decisions`. Developers can view their own requests. The requester cannot decide their own request. Retry the exact tool name and arguments with `aegistrace/approvalId` in the MCP `tools/call` `_meta`; include the original `aegistrace/runId` if the request used one. Approval is consumed before dispatch and cannot be reused, including after downstream failure. Requests expire after 15 minutes by default; set `AEGISTRACE_APPROVAL_TTL` in `.env` to change this, up to 24 hours. A policy version change invalidates outstanding approvals.

After a policy allows a tool call, the gateway blocks arguments containing email addresses, credential fields or assignments, bearer/basic tokens, supported API-key formats, or configured identifier literals. It never rewrites arguments before execution. Text and structured downstream results are redacted; binary or other uninspectable result content is blocked. Configure comma-separated identifier literals of 4–128 characters with `AEGISTRACE_SENSITIVE_IDENTIFIERS` in the local `.env`. Email and identifier redaction tokens are stable within a tenant while the bootstrap secret remains unchanged. Response metadata is omitted because it cannot be safely inspected in this stage.

Every tool call is limited per authenticated principal to 60 calls in a 60-second window, four concurrent calls, 65,536 JSON argument bytes, 1,048,576 sanitized response bytes, and a 10-second downstream call duration by default. Set the corresponding `AEGISTRACE_MAX_*` values in `.env` to change these limits. Administrators and developers can create a scoped, expiring run with `POST /api/v1/runs`; put its returned UUID in the MCP `tools/call` `_meta` field `aegistrace/runId`. Runs default to 100 calls, 15 minutes, and at most 10 active runs per principal. An allow policy with `maxCallsPerRun` requires a run ID; its effective call cap is the lower of the policy and configured run limits. Calls consume rate and run budgets when dispatched, including downstream failures. PostgreSQL transactions serialize reservations, and a short lease recovers concurrency slots after a gateway crash. Calls without a run ID still receive the per-principal limits.

The workspace ledger records run creation, authorization decisions and policy versions, tool intent before downstream dispatch, local rejections, and tool outcomes with latency. Outcomes are `COMPLETED`, `FAILED`, or `UNCERTAIN` when a downstream call throws; an intent left without an outcome after a crash appears in `unresolvedIntents`. Only an argument SHA-256 fingerprint and sanitized tool responses are persisted. Each event contains canonical JSON and a SHA-256 hash of the previous hash, a newline, and the event JSON. PostgreSQL row locks order concurrent appends. Administrators, security reviewers, and auditors can inspect `GET /api/v1/ledger/events?after=0&limit=100` and check the chain with `GET /api/v1/ledger/verify` in their workspace. Verification detects changed, missing, or reordered rows and a mismatched chain head. The ledger is tamper-evident, not immutable or tamper-proof: a database administrator able to rewrite the full chain and head can forge a new history.

Administrators, security reviewers, and auditors can submit `POST /api/v1/replays` with `{"after":0,"limit":100}` to replay a workspace ledger window. The gateway verifies the full chain, then sends at most 100 events and 1 MB of recorded data to the Python service through its authenticated `/internal/v1/replays` API. The LangGraph workflow uses recorded tool outcomes as stubs and never calls a live MCP tool. The response includes an inspected trajectory, outcome counters, final per-action states, an unresolved-intent count, a reproducibility fingerprint, and `window.complete` so partial windows are visible. Optional `expectedState` fields (including `actions`) and `expectedFingerprint` enable comparisons with a prior result. Repeating the same recorded window gives the same playback result; changing prompts or models would be a separate experimental run and would not make newly generated outputs deterministic. The Python service receives sanitized events from Java and has no ledger write access.

To run only PostgreSQL and start the application on the host, use `docker compose up -d postgres`, then export the values in `.env` to your shell (`set -a; . ./.env; set +a`) and run `DATABASE_URL="jdbc:postgresql://localhost:${POSTGRES_PORT:-5432}/${POSTGRES_DB}" DATABASE_USERNAME="$POSTGRES_USER" DATABASE_PASSWORD="$POSTGRES_PASSWORD" mvn -pl gateway spring-boot:run`.

## Verify

```sh
mvn -pl gateway verify
cd ai-engine && python3.12 -m venv .venv && .venv/bin/pip install -r requirements-dev.txt && .venv/bin/python -m pytest -q tests
```

The tests verify Spring Modulith module boundaries, the status API, Flyway migrations, PostgreSQL integration, downstream tool proxying, tenant isolation, role restrictions, credential revocation, policy decisions, immutable policy history, sensitive data protection, execution limits, approval workflows, ledger integrity, and replay isolation.

## Security and scope

The checked-in configuration contains no production credentials. `.env` is ignored by Git. Issued credentials contain 256 random bits; only their SHA-256 hashes are stored. The gateway accepts only stateless MCP protocol revision 2026-07-28, and the downstream URL must match `MCP_DOWNSTREAM_ALLOWED_HOSTS`; HTTP clients cannot register or change endpoints. Set `MCP_DOWNSTREAM_BEARER_TOKEN` to authenticate to a protected downstream. Use TLS in front of the gateway outside local development.

## License

Apache License 2.0. See [LICENSE](LICENSE).
