import { useState } from 'react'

export default function McpServers({ token, busy, call }) {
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

  return <div className="card">
    <h3>Additional MCP servers</h3>
    <p>Register reachable HTTP MCP servers. Their tools appear as <code>server__tool</code>.</p>
    <div className="console-actions"><button className="text-button" disabled={busy || !token} onClick={list}>List servers →</button></div>
    {servers.map(server => <div key={server.name} className="console-actions">
      <code>{server.name} — {server.url}</code>
      <button className="text-button" disabled={busy || !token} onClick={() => remove(server.name)}>Remove</button>
    </div>)}
    <input value={name} onChange={event => setName(event.target.value)} placeholder="server name, e.g. github" aria-label="MCP server name" />
    <input value={url} onChange={event => setUrl(event.target.value)} placeholder="https://approved-host.example/mcp" aria-label="MCP server URL" />
    <button className="text-button" disabled={busy || !token || !name || !url} onClick={register}>Register server →</button>
  </div>
}
