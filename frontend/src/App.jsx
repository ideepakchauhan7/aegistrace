import { useState } from 'react'

const GITHUB = 'https://github.com/ideepakchauhan7/aegistrace'
const nav = [['home', 'Overview'], ['playground', 'Playground'], ['architecture', 'Architecture'], ['docs', 'Docs'], ['benchmarks', 'Benchmarks'], ['console', 'Console']]
const scenarios = [
  { title: 'Allowed read', tag: 'LIVE', detail: 'Call the controlled read_status MCP tool through the gateway.', action: 'read' },
  { title: 'Policy block', tag: 'ILLUSTRATIVE', detail: 'A denied tool request returns before downstream dispatch.' },
  { title: 'Sensitive data', tag: 'ILLUSTRATIVE', detail: 'Sensitive arguments are blocked and inspectable responses are redacted.' },
  { title: 'Human approval', tag: 'ILLUSTRATIVE', detail: 'Scoped approval is consumed on one exact retry.' },
  { title: 'Trace inspection', tag: 'LIVE', detail: 'Read a verified window of recorded workspace events.', action: 'trace' },
  { title: 'Offline replay', tag: 'LIVE', detail: 'Play recorded outcomes without calling the MCP server again.', action: 'replay' },
]

function Card({ children, className = '' }) { return <div className={'card ' + className}>{children}</div> }
function Label({ children }) { return <span className="eyebrow">{children}</span> }
function Code({ children }) { return <pre className="code">{children}</pre> }

export default function App() {
  const [page, setPage] = useState(location.hash.slice(1) || 'home')
  const [token, setToken] = useState('')
  const [output, setOutput] = useState(null)
  const [busy, setBusy] = useState(false)
  const [workspace, setWorkspace] = useState(null)
  const [policy, setPolicy] = useState('schemaVersion: 1\nrules:\n  - id: allow-demo-status\n    priority: 10\n    effect: ALLOW\n    tools: [read_status]\n    roles: [ADMINISTRATOR, DEVELOPER]')

  function go(next) { location.hash = next; setPage(next); window.scrollTo(0, 0) }
  async function call(path, options = {}) {
    setBusy(true)
    try {
      const response = await fetch(path, {
        ...options,
        headers: { 'Authorization': 'Bearer ' + token, 'Content-Type': 'application/json',
          ...(path === '/mcp' ? { 'MCP-Protocol-Version': '2026-07-28', 'Accept': 'application/json, text/event-stream' } : {}),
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
  function requireToken() { if (token) return true; setOutput({ error: 'Enter a workspace credential to connect to the gateway.' }); return false }
  async function scenario(action) {
    if (!requireToken()) return
    if (action === 'read') return call('/mcp', { method: 'POST', body: JSON.stringify({
      jsonrpc: '2.0', id: Date.now(), method: 'tools/call',
      params: { name: 'read_status', arguments: {} } }) })
    if (action === 'trace') return call('/api/v1/ledger/events?after=0&limit=20')
    if (action === 'replay') return call('/api/v1/replays', { method: 'POST', body: JSON.stringify({ after: 0, limit: 20 }) })
  }
  async function me() {
    if (!requireToken()) return
    const result = await call('/api/v1/me')
    if (result.status === 200) setWorkspace(result.body)
  }

  return <div className="app">
    <header className="topbar">
      <button className="brand" onClick={() => go('home')} aria-label="AegisTrace home"><span className="brandmark">A</span><span>AEGIS<span className="brand-light">TRACE</span></span></button>
      <nav aria-label="Primary">{nav.map(([id, title]) => <button key={id} className={page === id ? 'active' : ''} onClick={() => go(id)}>{title}</button>)}</nav>
      <a className="github" href={GITHUB} target="_blank" rel="noreferrer">GitHub ↗</a>
    </header>
    <main>
      {page === 'home' && <>
        <section className="hero"><div><Label>CONTROL PLANE FOR AGENT ACTIONS</Label><h1>Know what your agents <em>can do.</em><br />See what they <em>did.</em></h1><p>A security gateway for MCP tool calls. Enforce policy, protect sensitive data, approve risky actions, and replay recorded executions with evidence you can inspect.</p><div className="hero-actions"><button className="primary" onClick={() => go('playground')}>Explore the playground <span>↗</span></button><button className="secondary" onClick={() => go('docs')}>Read the quick start</button></div></div><div className="hero-panel"><div className="panel-top"><span className="dots">● ● ●</span><span>EXECUTION TRACE</span><span>01 / 04</span></div><div className="trace-line"><b>01</b><span>Agent requested <strong>read_status</strong></span><i>REQUEST</i></div><div className="trace-line"><b>02</b><span>Policy evaluated · version 3</span><i className="green">ALLOW</i></div><div className="trace-line"><b>03</b><span>Downstream response sanitized</span><i className="green">SAFE</i></div><div className="trace-line"><b>04</b><span>Outcome added to ledger</span><i>RECORDED</i></div><div className="panel-foot">ILLUSTRATIVE TRACE <span>NO LIVE EXECUTION</span></div></div></section>
        <section className="section"><Label>WHY AEGISTRACE</Label><h2>Security at the point of action.</h2><div className="grid three"><Card><span className="icon">◇</span><h3>Enforce</h3><p>Deny by default, apply versioned policy, and bound calls by rate, concurrency, and run budget.</p></Card><Card><span className="icon">⌁</span><h3>Protect</h3><p>Block sensitive arguments before dispatch and redact inspectable downstream responses.</p></Card><Card><span className="icon">◎</span><h3>Understand</h3><p>Inspect a tamper-evident ledger, replay recorded events, and compare evaluation outcomes.</p></Card></div></section>
        <section className="section dark-band"><div><Label>OPEN SOURCE INFRASTRUCTURE</Label><h2>Built for a real integration path.</h2><p>Java owns the gateway and authorization boundary. Python handles offline replay and evaluation. PostgreSQL holds the execution record.</p></div><button className="secondary" onClick={() => go('architecture')}>Explore architecture →</button></section>
      </>}
      {page === 'playground' && <section className="section page"><Label>SECURITY PLAYGROUND</Label><h1>Follow an agent action.</h1><p className="intro">Explore the six core scenarios. Connected actions use your own workspace credential and the controlled demo MCP server. Illustrative cards show product behavior without issuing a request.</p><div className="notice">A no-account public guest session is not available in this build. Connected actions require a local or authorized gateway credential.</div><Credential token={token} setToken={setToken} /><div className="grid two">{scenarios.map((item, index) => <Card key={item.title}><div className="card-head"><span className="number">0{index + 1}</span><span className={'tag ' + (item.tag === 'LIVE' ? 'live' : '')}>{item.tag}</span></div><h3>{item.title}</h3><p>{item.detail}</p>{item.action && <button className="text-button" disabled={busy} onClick={() => scenario(item.action)}>Run connected scenario →</button>}</Card>)}</div><Result output={output} /></section>}
      {page === 'architecture' && <section className="section page"><Label>SYSTEM DESIGN</Label><h1>One boundary. Clear ownership.</h1><p className="intro">The gateway mediates agent tool traffic. The replay service works only with recorded events.</p><div className="architecture"><Card><small>01 / ENTRY</small><h3>Agent + MCP client</h3><p>Calls enter with scoped credentials.</p></Card><span>→</span><Card><small>02 / CONTROL</small><h3>Java gateway</h3><p>Identity, policy, budgets, approvals, redaction, ledger.</p></Card><span>→</span><Card><small>03 / EXECUTION</small><h3>Controlled MCP server</h3><p>Only authorized calls reach downstream tools.</p></Card></div><div className="grid two"><Card><small>04 / RECORD</small><h3>PostgreSQL ledger</h3><p>Canonical events and SHA-256 chain expose tampering within the trust boundary.</p></Card><Card><small>05 / ANALYZE</small><h3>Python replay + evaluation</h3><p>Recorded events and submitted observations produce reproducible analysis without tool side effects.</p></Card></div></section>}
      {page === 'docs' && <section className="section page"><Label>DEVELOPER DOCS</Label><h1>Get a local gateway running.</h1><p className="intro">Start the stack, create a tenant, publish an allow rule, and call the controlled demo tool.</p><div className="steps"><Card><small>01 / START</small><h3>Configure and run</h3><Code>{'cp .env.example .env\n# Set a database password and two distinct 32+ character tokens\ndocker compose up --build'}</Code></Card><Card><small>02 / PROVISION</small><h3>Create a tenant</h3><Code>{'curl -X POST http://localhost:8080/api/v1/tenants \\\n  -H "Authorization: Bearer $AEGISTRACE_BOOTSTRAP_TOKEN" \\\n  -H "Content-Type: application/json" \\\n  -d \'{"slug":"demo","name":"Demo","adminName":"Admin"}\''}</Code><p>Save the returned administrator credential securely. It is shown once.</p></Card><Card><small>03 / POLICY</small><h3>Allow the demo tool</h3><Code>{policy}</Code><p>Publish this YAML to <code>POST /api/v1/policies/workspaces/{'{workspaceId}'}/versions</code>.</p></Card></div><a className="text-button" href={GITHUB + '#readme'} target="_blank" rel="noreferrer">Full API guide on GitHub ↗</a></section>}
      {page === 'benchmarks' && <section className="section page"><Label>BENCHMARKS & EVIDENCE</Label><h1>Measurements need provenance.</h1><p className="intro">The current evaluation suite defines 270 synthetic cases across nine attack and failure categories. Report scoring is reproducible; measured gateway results have not been published.</p><div className="grid three"><Card><strong className="big">270</strong><h3>Planned cases</h3><p>20 adversarial or fault cases and 10 benign controls per category.</p></Card><Card><strong className="big">09</strong><h3>Categories</h3><p>Prompt injection, access, secrets, protocol, policy, timeouts, failures, budgets, approvals.</p></Card><Card><strong className="big">—</strong><h3>Measured pass rate</h3><p>Pending an isolated gateway run with raw observations and environment details.</p></Card></div><div className="notice">Synthetic fixture reports are not evidence of production security or throughput.</div></section>}
      {page === 'console' && <section className="section page"><Label>DEVELOPER CONSOLE</Label><h1>Inspect your workspace.</h1><p className="intro">Use an authorized workspace credential to inspect identity, traces, approvals, ledger health, and replay. The credential stays in this page's memory.</p><Credential token={token} setToken={setToken} /><div className="console-actions"><button className="primary" disabled={busy} onClick={me}>Connect workspace</button><button className="secondary" disabled={busy} onClick={() => requireToken() && call('/api/v1/approvals')}>Approval inbox</button><button className="secondary" disabled={busy} onClick={() => requireToken() && call('/api/v1/ledger/verify')}>Verify ledger</button><button className="secondary" disabled={busy} onClick={() => scenario('trace')}>Trace explorer</button><button className="secondary" disabled={busy} onClick={() => scenario('replay')}>Replay lab</button></div>{workspace && <Card><h3>Current identity</h3><Code>{JSON.stringify(workspace, null, 2)}</Code></Card>}<Result output={output} /><div className="grid two"><Card><h3>Policy Studio</h3><textarea value={policy} onChange={event => setPolicy(event.target.value)} aria-label="Policy YAML" /><button className="text-button" disabled={busy} onClick={() => requireToken() && call('/api/v1/policies/validate', { method: 'POST', body: JSON.stringify({ sourceYaml: policy }) })}>Validate policy →</button></Card><Card><h3>Evaluation Lab</h3><p>The Python service scores a complete 270-case observation set. Submit data through its authenticated internal API after running an isolated target.</p><p>Agent registration and configurable MCP endpoints are not exposed by the current gateway API.</p></Card></div></section>}
    </main><footer><span>AEGISTRACE <small>© 2026 · Apache 2.0</small></span><a href={GITHUB} target="_blank" rel="noreferrer">Source on GitHub ↗</a></footer>
  </div>
}

function Credential({ token, setToken }) { return <label className="credential">Workspace credential <input type="password" autoComplete="off" value={token} onChange={event => setToken(event.target.value)} placeholder="Paste an authorized workspace token" /><span>Stored only in this browser tab's memory.</span></label> }
function Result({ output }) { return output && <Card className="result"><div className="card-head"><h3>Response</h3><span className="tag">{output.status ?? 'ERROR'}</span></div><Code>{JSON.stringify(output.body ?? output.error, null, 2)}</Code></Card> }
