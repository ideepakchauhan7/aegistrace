# AegisTrace MCP connector

The connector is the only MCP server your agent should configure. It presents tools from
the AegisTrace gateway and optional local stdio MCP servers. Every local tool call asks
the gateway for authorization before the child process runs and sends the result back
through the gateway for redaction and ledger recording. If either request fails, the
connector returns an error instead of the tool result.

To run the connector from a source checkout instead of npm, run `npm ci` in
`connector/` and use `node connector/bin/aegistrace-mcp.mjs` in place of
`npx -y aegistrace-mcp`.

## Run AegisTrace locally

Install Docker and Node.js 22.12 or later, then clone the AegisTrace repository. In
the repository root, run:

```sh
npx -y aegistrace-mcp local up --source .
```

On first use, the command writes random, distinct secrets to `.env` with permissions
`0600`, then runs `docker compose up --build -d`. It preserves an existing `.env`.
Create a tenant with the bootstrap credential as described on the site's Docs page,
then issue an `AGENT` credential in the Console. The local MCP URL is normally
`http://localhost:3000/mcp` (or the configured `FRONTEND_PORT`).

## Connect to a local or hosted gateway

The MCP client configuration below downloads the connector through `npx`; no separate npm installation is needed.

Give the agent process `AEGISTRACE_TOKEN` through its environment or secret manager.
Do not place it in command arguments or a shared MCP configuration file. The token
identifies the principal and workspace on every HTTP request. Set the URL to the
gateway's `/mcp` endpoint; non-local URLs must use HTTPS.

An agent that accepts stdio MCP servers can use this configuration:

```json
{
  "mcpServers": {
    "aegistrace": {
      "command": "npx",
      "args": ["-y", "aegistrace-mcp", "connect", "--url", "https://your-gateway.example/mcp", "--config", "/absolute/path/local-servers.json"]
    }
  }
}
```

For a local gateway, replace the URL with `http://localhost:3000/mcp`. If there are
no local tool servers, omit `--config`.

`local-servers.json` can start any stdio MCP server on the user's computer:

```json
{
  "servers": [
    {
      "name": "filesystem",
      "command": "npx",
      "args": ["-y", "@modelcontextprotocol/server-filesystem", "/allowed/path"]
    }
  ]
}
```

The connector exposes a local tool as `filesystem__<tool-name>`. Publish an
AegisTrace policy for that exact name and the agent's role before calling it. The
local server inherits only basic process variables; use `envFrom` to pass selected
environment variable names to that child process. It never receives the AegisTrace
token from the connector.

For hosted HTTP MCP servers, an administrator registers each approved endpoint in
Console → Hosted HTTP MCP servers. Their tools appear as `<server-name>__<tool-name>`.
The endpoint host must be in the operator's `MCP_DOWNSTREAM_ALLOWED_HOSTS` setting.
The existing default downstream remains available under its original tool names.
Restart the agent's MCP connection after adding or removing a server so the tool list
is refreshed.

Remove direct MCP server entries from the agent's configuration. AegisTrace can only
check calls routed through it. A local connector runs with the user's permissions;
the gateway can authorize and record its calls, but cannot prevent a user from
starting the original local server outside the connector.
