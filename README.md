<p align="center">
  <img src="./frontend/public/favicon.svg" alt="AegisTrace logo" width="96">
</p>

<h1 align="center">AegisTrace</h1>

<p align="center"><strong>Put every AI agent tool call under control.</strong></p>

<p align="center">
  <a href="https://aegistrace.ideepakchauhan7.workers.dev">Open the live demo</a> ·
  <a href="#run-it-yourself">Run it yourself</a> ·
  <a href="https://github.com/ideepakchauhan7/aegistrace">View source</a>
</p>

<p align="center">
  <img src="./docs/images/aegistrace-flow.svg" alt="Agent requests pass through AegisTrace policy checks before reaching tools. Decisions are recorded for review and replay." width="100%">
</p>

AegisTrace is an open-source security gateway for AI agents and MCP tools. It enforces policy before tools run, protects sensitive data, routes risky actions for approval, and records evidence for review.

**Control. Protect. Approve. Replay.**

## Try it

Visit the **[live interactive demo](https://aegistrace.ideepakchauhan7.workers.dev)**. No account or API key needed. Explore six controlled scenarios in an isolated 15-minute workspace.

## Run it yourself

You only need Docker Compose:

```sh
git clone https://github.com/ideepakchauhan7/aegistrace.git
cd aegistrace
cp .env.example .env
```

In `.env`, replace `POSTGRES_PASSWORD` and set two **different random secrets** (at least 32 characters) for `AEGISTRACE_BOOTSTRAP_TOKEN` and `AEGISTRACE_REPLAY_INTERNAL_TOKEN`. Then start the app:

```sh
docker compose up --build
```

Open **<http://localhost:3000>** and start the demo. The gateway runs at <http://localhost:8080>.

## Connect an agent

The [MCP connector](connector/README.md) presents one AegisTrace MCP connection to an
agent. It supports a locally run gateway or a hosted gateway with an agent credential.
It can also start local stdio MCP servers, request a gateway decision before each local
tool call, and report the outcome. Administrators can register additional reachable
HTTP MCP servers in the Console. Install the published connector in your agent's
Node.js project with `npm i aegistrace-mcp`, then configure the agent as described in
the [connector guide](connector/README.md).

Hosted users can sign up with email and password after verifying their email address.
Each account receives a private workspace and can issue an agent credential in Console.

## What you can do

- **Enforce** workspace policies before an agent reaches a tool.
- **Protect** sensitive inputs and redact supported data in tool responses.
- **Approve** high-risk actions with a separate human reviewer.
- **Inspect and replay** tamper-evident records without rerunning live tools.

**270/270** controlled security-test observations matched expectations.*<br>
*Synthetic test results; not a production security guarantee.*

## Built for clarity

Java gateway · PostgreSQL ledger · Python replay and evaluation · MCP

See [benchmark data](benchmarks/results/), [deployment notes](deploy/README.md), and the [Apache 2.0 license](LICENSE).

> **Under active development.** The ledger is tamper-evident, not tamper-proof. Review the deployment and security requirements before production use.
