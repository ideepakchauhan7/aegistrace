import { useState } from 'react'

const GITHUB = 'https://github.com/ideepakchauhan7/aegistrace'
const nav = [['home', 'Overview'], ['playground', 'Playground'], ['architecture', 'Architecture'], ['docs', 'Docs'], ['benchmarks', 'Benchmarks'], ['console', 'Console']]
const scenarios = [
  { title: 'Allowed read', tag: 'LIVE', detail: 'Call the controlled read_status MCP tool through the gateway.', action: 'read' },
  { title: 'Policy block', tag: 'LIVE', detail: 'The blocked_status tool is denied before downstream dispatch.', action: 'blocked' },
  { title: 'Sensitive data', tag: 'LIVE', detail: 'A synthetic email from read_secret is redacted before delivery.', action: 'secret' },
  { title: 'Human approval', tag: 'LIVE', detail: 'A separate demo reviewer approves one exact retry.', action: 'approval' },
  { title: 'Trace inspection', tag: 'LIVE', detail: 'Read a verified window of recorded workspace events.', action: 'trace' },
  { title: 'Offline replay', tag: 'LIVE', detail: 'Play recorded outcomes without calling the MCP server again.', action: 'replay' },
]

function Card({ children, className = '' }) { return <div className={'card ' + className}>{children}</div> }
function Label({ children }) { return <span className="eyebrow">{children}</span> }
function Code({ children }) { return <pre className="code">{children}</pre> }

export default function App() {
  const [page, setPage] = useState(location.hash.slice(1) || 'home')
  const [menuOpen, setMenuOpen] = useState(false)
  const [token, setToken] = useState('')
  const [guest, setGuest] = useState(null)
  const [output, setOutput] = useState(null)
  const [busy, setBusy] = useState(false)
  const [workspace, setWorkspace] = useState(null)
  const [policy, setPolicy] = useState('schemaVersion: 1\nrules:\n  - id: allow-demo-status\n    priority: 10\n    effect: ALLOW\n    tools: [read_status]\n    roles: [ADMINISTRATOR, DEVELOPER]')
  const [workspaceSlug, setWorkspaceSlug] = useState('')
  const [memberName, setMemberName] = useState('')
  const [memberRole, setMemberRole] = useState('DEVELOPER')
  const [memberKind, setMemberKind] = useState('AGENT')
  const [credentialId, setCredentialId] = useState('')
  const [evaluationInput, setEvaluationInput] = useState('')
  const [downstreamUrl, setDownstreamUrl] = useState('')

  function go(next) { location.hash = next; setPage(next); setMenuOpen(false); window.scrollTo(0, 0) }
  async function call(path, options = {}, credential = token) {
    setBusy(true)
    try {
      const response = await fetch(path, {
        ...options,
        headers: { 'Authorization': 'Bearer ' + credential, 'Content-Type': 'application/json',
          ...(path === '/mcp' ? { 'MCP-Protocol-Version': '2026-07-28', 'Mcp-Method': 'tools/call', 'Accept': 'application/json, text/event-stream' } : {}),
          ...options.headers },
      })
      const raw = await response.text()
      let body
      try { body = JSON.parse(raw) } catch { body = raw }
      const result = { status: response.status, body }
      setOutput(result)
      return result
    } catch (error) {
      const result = { error: error.message }
      setOutput(result)
      return result
    } finally { setBusy(false) }
  }
  async function startGuest() {
    setBusy(true)
    try {
      const response = await fetch('/api/v1/demo/sessions', { method: 'POST' })
      const body = await response.json()
      if (!response.ok) throw new Error(body.detail || 'Guest capacity reached')
      setGuest(body)
      setOutput({ status: 201, body: { message: 'Isolated guest workspace ready', expiresAt: body.expiresAt, requestLimit: body.requestLimit } })
    } catch (error) { setOutput({ error: error.message }) }
    finally { setBusy(false) }
  }
  function requireToken() { if (token) return true; setOutput({ error: 'Enter a workspace credential to connect to the gateway.' }); return false }
  async function scenario(action) {
    if (!guest && !requireToken()) return
    const actor = guest?.developerToken || token
    const reviewer = guest?.reviewerToken || token
    const tool = async (name, meta) => call('/mcp', { method: 'POST', body: JSON.stringify({
      jsonrpc: '2.0', id: Date.now(), method: 'tools/call',
      params: { name, arguments: {}, _meta: { 'io.modelcontextprotocol/protocolVersion': '2026-07-28', 'io.modelcontextprotocol/clientCapabilities': {}, ...(meta || {}) } } }),
      headers: { 'Mcp-Name': name } }, actor)
    if (action === 'read') return tool('read_status')
    if (action === 'blocked') return tool('blocked_status')
    if (action === 'secret') return tool('read_secret')
    if (action === 'approval') {
      if (!guest) { setOutput({ error: 'Use a guest session for the independent demo reviewer.' }); return }
      const pending = await tool('approval_status')
      const match = JSON.stringify(pending.body).match(/approval ID ([0-9a-f-]{36})/)
      if (!match) return pending
      const decided = await call('/api/v1/approvals/' + match[1] + '/decisions',
        { method: 'POST', body: JSON.stringify({ decision: 'APPROVE' }) }, reviewer)
      if (decided.status !== 200) return decided
      return tool('approval_status', { 'aegistrace/approvalId': match[1] })
    }
    if (action === 'trace') return call('/api/v1/ledger/events?after=0&limit=20', {}, reviewer)
    if (action === 'replay') return call('/api/v1/replays', { method: 'POST', body: JSON.stringify({ after: 0, limit: 20 }) }, reviewer)
  }
  async function me() {
    if (!requireToken()) return
    const result = await call('/api/v1/me')
    if (result.status === 200) setWorkspace(result.body)
  }

  return <div className="app">
    <header className="topbar">
      <button className="brand" onClick={() => go('home')} aria-label="AegisTrace home"><span className="brandmark"><span /></span><span>AegisTrace</span></button>
      <button className="menu-toggle" aria-expanded={menuOpen} aria-controls="primary-nav" aria-label={menuOpen ? 'Close menu' : 'Open menu'} onClick={() => setMenuOpen(!menuOpen)}><span /><span /><span /></button>
      <nav id="primary-nav" className={menuOpen ? 'menu-open' : ''} aria-label="Primary">{nav.map(([id, title]) => <button key={id} className={page === id ? 'active' : ''} onClick={() => go(id)}>{title}</button>)}</nav>
      <a className="github" href={GITHUB} target="_blank" rel="noreferrer">View source <span aria-hidden="true">↗</span></a>
    </header>
    <main>
      {page === 'home' && <>
        <section className="hero"><div className="hero-copy"><h1>Every agent action, under control.</h1><p>One security gateway for your agents and their tools. Enforce policy, protect data, approve sensitive actions, and keep evidence you can inspect.</p><div className="hero-actions"><button className="primary" onClick={() => go('playground')}>Explore the playground <span>↗</span></button></div></div></section>
        <section className="section network-section"><Label>FROM REQUEST TO RECORD</Label><h2>One boundary for every agent action.</h2><p>Identity, policy, execution, and evidence work together at the point where an agent calls a tool.</p><div className="hero-visual"><div className="visual-orbit orbit-one" /><div className="visual-orbit orbit-two" /><div className="visual-core"><span>AGENT</span><span className="core-line" /><span>TOOL</span></div><div className="visual-caption">ONE BOUNDARY. EVERY ACTION.</div><div className="hero-panel"><div className="panel-top"><span className="dots">● ● ●</span><span>EXECUTION TRACE</span><span>01 / 04</span></div><div className="trace-line"><b>01</b><span>Agent requested <strong>read_status</strong></span><i>REQUEST</i></div><div className="trace-line"><b>02</b><span>Policy evaluated · version 3</span><i className="green">ALLOW</i></div><div className="trace-line"><b>03</b><span>Downstream response sanitized</span><i className="green">SAFE</i></div><div className="trace-line"><b>04</b><span>Outcome added to ledger</span><i>RECORDED</i></div><div className="panel-foot">ILLUSTRATIVE TRACE <span>NO LIVE EXECUTION</span></div></div></div><div className="platform-strip" aria-label="AegisTrace platform capabilities"><strong>Identity</strong><i>→</i><strong>Policy</strong><i>→</i><strong>Execution</strong><i>→</i><strong>Evidence</strong></div></section>
        <section className="section"><Label>WHY AEGISTRACE</Label><h2>Security at the point of action.</h2><div className="grid three"><Card><span className="icon">◇</span><h3>Enforce</h3><p>Deny by default, apply versioned policy, and bound calls by rate, concurrency, and run budget.</p></Card><Card><span className="icon">⌁</span><h3>Protect</h3><p>Block sensitive arguments before dispatch and redact inspectable downstream responses.</p></Card><Card><span className="icon">◎</span><h3>Understand</h3><p>Inspect a tamper-evident ledger, replay recorded events, and compare evaluation outcomes.</p></Card></div></section>
        <section className="section dark-band"><div><Label>OPEN SOURCE INFRASTRUCTURE</Label><h2>Built for a real integration path.</h2><p>Java owns the gateway and authorization boundary. Python handles offline replay and evaluation. PostgreSQL holds the execution record.</p></div><button className="secondary" onClick={() => go('architecture')}>Explore architecture →</button></section>
      </>}
      {page === 'playground' && <section className="section page"><Label>SECURITY PLAYGROUND</Label><h1>Follow an agent action.</h1><p className="intro">Start a short lived, isolated guest session. The six actions use the controlled demo MCP server and the real gateway, ledger, approval, and replay APIs. No account or personal key is needed.</p><button className="primary" disabled={busy || Boolean(guest)} onClick={startGuest}>{guest ? 'Guest session ready' : 'Start guest demo →'}</button>{guest && <p>Session expires at {new Date(guest.expiresAt).toLocaleTimeString()}. Refresh to discard its credentials.</p>}<div className="grid two">{scenarios.map((item, index) => <Card key={item.title}><div className="card-head"><span className="number">0{index + 1}</span><span className="tag live">LIVE</span></div><h3>{item.title}</h3><p>{item.detail}</p><button className="text-button" disabled={busy || !guest} onClick={() => scenario(item.action)}>Run scenario →</button></Card>)}</div><Result output={output} /></section>}
      {page === 'architecture' && <section className="section page"><Label>SYSTEM DESIGN</Label><h1>One boundary. Clear ownership.</h1><p className="intro">The gateway mediates agent tool traffic. The replay service works only with recorded events.</p><div className="architecture"><Card><small>01 / ENTRY</small><h3>Agent + MCP client</h3><p>Calls enter with scoped credentials.</p></Card><span>→</span><Card><small>02 / CONTROL</small><h3>Java gateway</h3><p>Identity, policy, budgets, approvals, redaction, ledger.</p></Card><span>→</span><Card><small>03 / EXECUTION</small><h3>Controlled MCP server</h3><p>Only authorized calls reach downstream tools.</p></Card></div><div className="grid two"><Card><small>04 / RECORD</small><h3>PostgreSQL ledger</h3><p>Canonical events and SHA-256 chain expose tampering within the trust boundary.</p></Card><Card><small>05 / ANALYZE</small><h3>Python replay + evaluation</h3><p>Recorded events and submitted observations produce reproducible analysis without tool side effects.</p></Card></div></section>}
      {page === 'docs' && <section className="section page"><Label>DEVELOPER DOCS</Label><h1>Get a local gateway running.</h1><p className="intro">Start the stack, create a tenant, publish an allow rule, and call the controlled demo tool.</p><div className="steps"><Card><small>01 / START</small><h3>Configure and run</h3><Code>{'cp .env.example .env\n# Set a database password and two distinct 32+ character tokens\ndocker compose up --build'}</Code></Card><Card><small>02 / PROVISION</small><h3>Create a tenant</h3><Code>{'curl -X POST http://localhost:8080/api/v1/tenants \\\n  -H "Authorization: Bearer $AEGISTRACE_BOOTSTRAP_TOKEN" \\\n  -H "Content-Type: application/json" \\\n  -d \'{"slug":"demo","name":"Demo","adminName":"Admin"}\''}</Code><p>Save the returned administrator credential securely. It is shown once.</p></Card><Card><small>03 / POLICY</small><h3>Allow the demo tool</h3><Code>{policy}</Code><p>Publish this YAML to <code>POST /api/v1/policies/workspaces/{'{workspaceId}'}/versions</code>.</p></Card></div><a className="text-button" href={GITHUB + '#readme'} target="_blank" rel="noreferrer">Full API guide on GitHub ↗</a></section>}
      {page === 'benchmarks' && <section className="section page"><Label>BENCHMARKS & EVIDENCE</Label><h1>Measurements need provenance.</h1><p className="intro">These results came from an isolated Compose stack on a shared local host. Raw requests, observations, environment settings, and reproduction commands are in the repository.</p><div className="grid three"><Card><strong className="big">50k</strong><h3>Gateway requests</h3><p>500 concurrent workers; 314.97 requests/second and zero recorded request errors.</p></Card><Card><strong className="big">8.37s</strong><h3>Gateway p99</h3><p>The direct demo server p99 was 6.84s. The difference includes auth, database, policy, ledger, and proxy work.</p></Card><Card><strong className="big">270/270</strong><h3>Controlled cases</h3><p>Nine synthetic security categories matched expectations, including 90 benign controls.</p></Card></div><div className="notice">These deterministic demo results do not establish production capacity or broad security. Prompt injection cases measure blocked follow-up tool calls, not prompt detection.</div><a className="text-button" href={GITHUB + '/tree/main/benchmarks/results'} target="_blank" rel="noreferrer">Inspect raw results and methods ↗</a></section>}
      {page === 'console' && <section className="section page"><Label>DEVELOPER CONSOLE</Label><h1>Manage your workspace.</h1><p className="intro">Use an authorized workspace credential. The credential stays in this page's memory; role checks remain at the gateway.</p><Credential token={token} setToken={setToken} /><div className="console-actions"><button className="primary" disabled={busy} onClick={me}>Connect workspace</button><button className="secondary" disabled={busy} onClick={() => requireToken() && call('/api/v1/approvals')}>Approval inbox</button><button className="secondary" disabled={busy} onClick={() => requireToken() && call('/api/v1/ledger/verify')}>Verify ledger</button><button className="secondary" disabled={busy} onClick={() => scenario('trace')}>Trace explorer</button><button className="secondary" disabled={busy} onClick={() => scenario('replay')}>Replay lab</button></div>{workspace && <Card><h3>Current identity</h3><Code>{JSON.stringify(workspace, null, 2)}</Code></Card>}<Result output={output} /><div className="grid two">
        <Card><h3>Workspaces</h3><p>Tenant administrators can list and create workspaces.</p><button className="text-button" disabled={busy} onClick={() => requireToken() && call('/api/v1/workspaces')}>List workspaces →</button><input value={workspaceSlug} onChange={event => setWorkspaceSlug(event.target.value)} placeholder="new-workspace-slug" aria-label="Workspace slug" /><button className="text-button" disabled={busy || !workspaceSlug} onClick={() => requireToken() && call('/api/v1/workspaces', { method: 'POST', body: JSON.stringify({ slug: workspaceSlug, name: workspaceSlug }) })}>Create workspace →</button></Card>
        <Card><h3>Agents and credentials</h3><p>Issue a scoped credential for an agent or user. Copy the returned token once.</p><input value={memberName} onChange={event => setMemberName(event.target.value)} placeholder="principal name" aria-label="Principal name" /><select value={memberKind} onChange={event => setMemberKind(event.target.value)} aria-label="Principal kind"><option>AGENT</option><option>USER</option></select><select value={memberRole} onChange={event => setMemberRole(event.target.value)} aria-label="Workspace role"><option>DEVELOPER</option><option>SECURITY_REVIEWER</option><option>AUDITOR</option><option>ADMINISTRATOR</option></select><button className="text-button" disabled={busy || !workspace || !memberName} onClick={() => requireToken() && call('/api/v1/memberships', { method: 'POST', body: JSON.stringify({ workspaceId: workspace.workspaceId, name: memberName, kind: memberKind, role: memberRole }) })}>Issue credential →</button><input value={credentialId} onChange={event => setCredentialId(event.target.value)} placeholder="credential UUID to revoke" aria-label="Credential ID" /><button className="text-button" disabled={busy || !credentialId} onClick={() => requireToken() && call('/api/v1/credentials/' + encodeURIComponent(credentialId), { method: 'DELETE' })}>Revoke credential →</button></Card>
        <Card><h3>Policy Studio</h3><textarea value={policy} onChange={event => setPolicy(event.target.value)} aria-label="Policy YAML" /><div className="console-actions"><button className="text-button" disabled={busy} onClick={() => requireToken() && call('/api/v1/policies/validate', { method: 'POST', body: JSON.stringify({ sourceYaml: policy }) })}>Validate →</button><button className="text-button" disabled={busy || !workspace} onClick={() => requireToken() && call('/api/v1/policies/workspaces/' + workspace.workspaceId + '/versions', { method: 'POST', body: JSON.stringify({ sourceYaml: policy }) })}>Publish →</button><button className="text-button" disabled={busy || !workspace} onClick={() => requireToken() && call('/api/v1/policies/workspaces/' + workspace.workspaceId + '/versions')}>Versions →</button></div></Card>
        <Card><h3>MCP endpoint</h3><p>Your agent calls <code>{location.origin}/mcp</code>. A workspace administrator can select a downstream server whose host the operator has explicitly allowlisted. Enter only a server you own or are authorized to use.</p><input value={downstreamUrl} onChange={event => setDownstreamUrl(event.target.value)} placeholder="https://approved-host.example/mcp" aria-label="Downstream MCP URL" /><div className="console-actions"><button className="text-button" disabled={busy} onClick={async () => { if (!requireToken()) return; const result = await call('/api/v1/mcp/downstream'); if (result.status === 200) setDownstreamUrl(result.body.url) }}>Current endpoint →</button><button className="text-button" disabled={busy || !downstreamUrl} onClick={() => requireToken() && call('/api/v1/mcp/downstream', { method: 'PUT', body: JSON.stringify({ url: downstreamUrl }) })}>Configure endpoint →</button></div></Card>
        <Card><h3>Evaluation Lab</h3><p>Fetch the 270-case plan, run it against an authorized isolated system, then paste observed results as JSON. The report is scored by the Python evaluation service.</p><button className="text-button" disabled={busy} onClick={() => requireToken() && call('/api/v1/evaluations/suite?seed=7')}>Load case plan →</button><textarea value={evaluationInput} onChange={event => setEvaluationInput(event.target.value)} aria-label="Evaluation observations JSON" placeholder='{"schemaVersion":1,"seed":7,"target":"isolated-gateway","observations":[...]}' /><button className="text-button" disabled={busy || !evaluationInput} onClick={() => { if (!requireToken()) return; try { call('/api/v1/evaluations', { method: 'POST', body: JSON.stringify(JSON.parse(evaluationInput)) }) } catch { setOutput({ error: 'Invalid JSON' }) } }}>Score observations →</button></Card>
      </div></section>}
    </main><footer><div><span className="footer-brand">AegisTrace</span><p>Keep every agent action in view.</p><small>© 2026 · Apache 2.0</small></div><div className="footer-links"><button onClick={() => go('playground')}>Playground ↗</button><button onClick={() => go('docs')}>Docs ↗</button><a href={GITHUB} target="_blank" rel="noreferrer">Source on GitHub ↗</a></div></footer>
  </div>
}

function Credential({ token, setToken }) { return <label className="credential">Workspace credential <input type="password" autoComplete="off" value={token} onChange={event => setToken(event.target.value)} placeholder="Paste an authorized workspace token" /><span>Stored only in this browser tab's memory.</span></label> }
function Result({ output }) { return output && <Card className="result"><div className="card-head"><h3>Response</h3><span className="tag">{output.status ?? 'ERROR'}</span></div><Code>{JSON.stringify(output.body ?? output.error, null, 2)}</Code></Card> }
