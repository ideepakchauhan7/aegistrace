import { useState } from 'react'

export default function McpServers({ authorized, busy, call }) {
  const [name, setName] = useState('')
  const [url, setUrl] = useState('')
  const [servers, setServers] = useState([])

  async function list() {
    const response = await call('/api/v1/mcp/servers')
    if (response.status === 200) setServers(response.body)
  }

  async function register() {
    const response = await call('/api/v1/mcp/servers', {
      method: 'POST', body: JSON.stringify({ name, url }),
    })
    if (response.status === 201) await list()
  }

  async function remove(serverName) {
    const response = await call('/api/v1/mcp/servers/' + encodeURIComponent(serverName), { method: 'DELETE' })
    if (response.status === 204) await list()
  }

  return <div id="console-http-servers" className="card">
    <h3>Hosted HTTP MCP servers</h3>
    <p>Register each reachable HTTP MCP endpoint by name. Its tools appear to the agent as <code>server__tool</code>. Local npx servers belong in the connector's config file above.</p>
    <div className="console-actions"><button className="text-button" disabled={busy || !authorized} onClick={list}>List servers →</button></div>
    {servers.map(server => <div key={server.name} className="console-actions">
      <code>{server.name} — {server.url}</code>
      <button className="text-button" disabled={busy || !authorized} onClick={() => remove(server.name)}>Remove</button>
    </div>)}
    <label>Server name<input value={name} onChange={event => setName(event.target.value)} placeholder="e.g. github" aria-label="MCP server name" /></label>
    <label>HTTP MCP endpoint<input type="url" value={url} onChange={event => setUrl(event.target.value)} placeholder="https://approved-host.example/mcp" aria-label="MCP server URL" /></label>
    <p>The AegisTrace operator must allowlist the endpoint host before registration.</p>
    <button className="text-button" disabled={busy || !authorized || !name || !url} onClick={register}>Register server →</button>
  </div>
}
