import { useEffect, useState } from 'react'
import Playground from './Playground.jsx'
import McpServers from './McpServers.jsx'
import Terminal from './Terminal.jsx'
import LoginPage from './LoginPage.jsx'
import './TopbarAuth.css'

const GITHUB = 'https://github.com/ideepakchauhan7/aegistrace'
const nav = [['home', 'Overview'], ['playground', 'Live demo'], ['architecture', 'Architecture'], ['docs', 'Docs'], ['benchmarks', 'Benchmarks'], ['connect', 'Connect'], ['console', 'Console']]
const docGroups = [
  {
    title: 'GET STARTED',
    topics: [
      { title: 'Overview', target: 'docs-overview' },
      { title: 'Quickstart', target: 'docs-quickstart' },
      { title: 'Create a workspace', target: 'docs-step-tenant' },
    ],
  },
  {
    title: 'KEEP TOOLS SAFE',
    topics: [
      { title: 'Identity and access', target: 'docs-security' },
      { title: 'Rules and approvals', target: 'docs-security' },
      { title: 'Private data', target: 'docs-security' },
    ],
  },
  {
    title: 'REVIEW ACTIVITY',
    topics: [
      { title: 'Activity log', target: 'docs-evidence' },
      { title: 'Replay a past run', target: 'docs-evidence' },
      { title: 'Test behavior', target: 'docs-evidence' },
    ],
  },
]
const docsTabs = {
  start: {
    title: 'Connect through AegisTrace',
    description: 'Choose a local or hosted gateway, then configure one MCP connection in your agent.',
    command: 'npx -y aegistrace-mcp local up --source .',
    target: 'docs-quickstart',
  },
  protect: {
    title: 'Check requests before tools run',
    description: 'AegisTrace checks who is calling and what they are allowed to do.',
    command: 'Agent → AegisTrace checks rules → Tool',
    target: 'docs-security',
  },
  review: {
    title: 'See what happened later',
    description: 'Review saved activity or replay it without calling a tool again.',
    command: 'Tool result → Activity log → Offline replay',
    target: 'docs-evidence',
  },
}
function Card({ children, className = '', id }) { return <div id={id} className={'card ' + className}>{children}</div> }
function Label({ children }) { return <span className="eyebrow">{children}</span> }
function Code({ children }) { return <pre className="code">{children}</pre> }

export default function App() {
  const [page, setPage] = useState(location.hash.slice(1) || 'home')
  const [menuOpen, setMenuOpen] = useState(false)
  const [token, setToken] = useState('')
  const [hostedSession, setHostedSession] = useState(null)
  const [authLoaded, setAuthLoaded] = useState(false)
  const [manualMode, setManualMode] = useState(false)
  const [agentName, setAgentName] = useState('my-agent')
  const [issuedAgent, setIssuedAgent] = useState(null)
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
  const [docsSearch, setDocsSearch] = useState('')
  const [docsTab, setDocsTab] = useState('start')
  const [activeDocTarget, setActiveDocTarget] = useState('docs-overview')
  useEffect(() => {
    let active = true
    async function loadHostedSession() {
      try {
        const response = await fetch('/api/v1/auth/session')
        if (!response.ok) throw new Error('Session unavailable')
        const session = await response.json()
        if (!active) return
        setHostedSession(session)
        if (session.authenticated) {
          setToken('')
          const identity = await fetch('/api/v1/me')
          if (identity.ok && active) setWorkspace(await identity.json())
        }
      } catch { if (active) setHostedSession({ authenticated: false, googleEnabled: false }) }
      finally { if (active) setAuthLoaded(true) }
    }
    loadHostedSession()
    return () => { active = false }
  }, [])
  const signedIn = Boolean(hostedSession?.authenticated)
  const googleEnabled = Boolean(hostedSession?.googleEnabled)
  async function refreshHostedSession() {
    const response = await fetch('/api/v1/auth/session', { credentials: 'same-origin' })
    const session = await response.json()
    setHostedSession(session)
    if (session.authenticated) {
      const identity = await fetch('/api/v1/me', { credentials: 'same-origin' })
      if (identity.ok) setWorkspace(await identity.json())
      go('console')
    }
  }
  const searchText = docsSearch.trim().toLowerCase()
  const visibleDocGroups = docGroups
    .map(group => ({ ...group, topics: group.topics.filter(topic =>
      `${group.title} ${topic.title}`.toLowerCase().includes(searchText)) }))
    .filter(group => group.topics.length > 0)
  const activeDocsTab = docsTabs[docsTab]

  function go(next) { location.hash = next; setPage(next); setMenuOpen(false); window.scrollTo(0, 0) }
  function goToDocsTarget(target) {
    setActiveDocTarget(target)
    document.getElementById(target)?.scrollIntoView({ behavior: 'smooth' })
  }
  async function call(path, options = {}, credential = token, showOutput = true) {
    setBusy(true)
    try {
      const response = await fetch(path, {
        ...options,
        credentials: 'same-origin',
        headers: { ...(credential ? { 'Authorization': 'Bearer ' + credential } : {}),
          ...(!credential && signedIn && !['GET', 'HEAD'].includes(options.method || 'GET')
            ? { 'X-CSRF-TOKEN': hostedSession.csrfToken } : {}),
          'Content-Type': 'application/json',
          ...(path === '/mcp' ? { 'MCP-Protocol-Version': '2026-07-28', 'Mcp-Method': 'tools/call', 'Accept': 'application/json, text/event-stream' } : {}),
          ...options.headers },
      })
      const raw = await response.text()
      let body
      try { body = JSON.parse(raw) } catch { body = raw }
      const result = { status: response.status, body }
      if (showOutput) setOutput(result)
      return result
    } catch (error) {
      const result = { error: error.message }
      if (showOutput) setOutput(result)
      return result
    } finally { setBusy(false) }
  }
  async function startGuest() {
    if (guest && new Date(guest.expiresAt).getTime() > Date.now() + 90000) return { ok: true, session: guest }
    setBusy(true)
    try {
      const response = await fetch('/api/v1/demo/sessions', { method: 'POST',
        headers: signedIn ? { 'X-CSRF-TOKEN': hostedSession.csrfToken } : {} })
      const body = await response.json().catch(() => ({}))
      if (!response.ok) throw new Error(response.status === 429 ? 'The public demo is at capacity. Please try again later.' : body.detail || `The demo could not start (HTTP ${response.status}). Please try again shortly.`)
      setGuest(body)
      setOutput({ status: 201, body: { message: 'Isolated guest workspace ready', expiresAt: body.expiresAt, requestLimit: body.requestLimit } })
      return { ok: true, session: body }
    } catch (error) { setOutput({ error: error.message }); return { error: error.message } }
    finally { setBusy(false) }
  }
  function requireToken() { if (token || signedIn) return true; setOutput({ error: 'Sign in or enter a workspace credential to connect to the gateway.' }); return false }
  async function scenario(action, approvalId, demoSession = guest) {
    if (!demoSession && !requireToken()) return
    const actor = demoSession?.developerToken || token
    const reviewer = demoSession?.reviewerToken || token
    const tool = async (name, meta) => call('/mcp', { method: 'POST', body: JSON.stringify({
      jsonrpc: '2.0', id: Date.now(), method: 'tools/call',
      params: { name, arguments: {}, _meta: { 'io.modelcontextprotocol/protocolVersion': '2026-07-28', 'io.modelcontextprotocol/clientCapabilities': {}, ...(meta || {}) } } }),
      headers: { 'Mcp-Name': name } }, actor)
    if (action === 'identity') return call('/api/v1/me', {}, actor)
    if (action === 'list') return call('/mcp', { method: 'POST', body: JSON.stringify({
      jsonrpc: '2.0', id: Date.now(), method: 'tools/list',
      params: { _meta: { 'io.modelcontextprotocol/protocolVersion': '2026-07-28',
        'io.modelcontextprotocol/clientCapabilities': {} } },
    }), headers: { 'Mcp-Method': 'tools/list' } }, actor)
    if (action === 'directory') return tool('directory__lookup_contact')
    if (action === 'read') return tool('read_status')
    if (action === 'blocked') return tool('blocked_status')
    if (action === 'secret') return tool('read_secret')
    if (action === 'approval') return tool('approval_status')
    if (action === 'approve') {
      if (!demoSession || !approvalId) return { error: 'Start a guest approval request first.' }
      const decided = await call('/api/v1/approvals/' + approvalId + '/decisions',
        { method: 'POST', body: JSON.stringify({ decision: 'APPROVE' }) }, reviewer)
      if (decided.status !== 200) return decided
      return tool('approval_status', { 'aegistrace/approvalId': approvalId })
    }
    if (action === 'trace') return call('/api/v1/ledger/events?after=0&limit=20', {}, reviewer)
    if (action === 'replay') return call('/api/v1/replays', { method: 'POST', body: JSON.stringify({ after: 0, limit: 20 }) }, reviewer)
  }
  async function me() {
    if (!requireToken()) return
    const result = await call('/api/v1/me')
    if (result.status === 200) setWorkspace(result.body)
  }
  async function issueAgentCredential() {
    if (!workspace || !agentName.trim()) return
    const result = await call('/api/v1/memberships', { method: 'POST',
      body: JSON.stringify({ workspaceId: workspace.workspaceId, name: agentName.trim(),
        kind: 'AGENT', role: 'DEVELOPER' }) }, '', false)
    if (result.status === 201) {
      setIssuedAgent(result.body)
      setCredentialId(result.body.credentialId)
      setOutput({ status: 201, body: { message: 'Agent credential issued. Copy it from the card below now.' } })
    } else setOutput(result)
  }
  async function signOut() {
    const response = await fetch('/api/v1/auth/logout', { method: 'POST', credentials: 'same-origin',
      headers: { 'X-CSRF-TOKEN': hostedSession.csrfToken } })
    if (!response.ok) { setOutput({ error: 'Sign out failed. Please try again.' }); return }
    setHostedSession({ authenticated: false, googleEnabled: true })
    setWorkspace(null)
    setIssuedAgent(null)
    setOutput(null)
    go('login')
  }

  return <div className={'app' + (page === 'docs' ? ' docs-active' : '')}>
    {page !== 'login' && <header className="topbar">
      <button className="brand" onClick={() => go('home')} aria-label="AegisTrace home"><span className="brandmark"><span /></span><span>AegisTrace</span></button>
      <button className="menu-toggle" aria-expanded={menuOpen} aria-controls="primary-nav" aria-label={menuOpen ? 'Close menu' : 'Open menu'} onClick={() => setMenuOpen(!menuOpen)}><span /><span /><span /></button>
      <nav id="primary-nav" className={menuOpen ? 'menu-open' : ''} aria-label="Primary">{nav.map(([id, title]) => <button key={id} className={page === id ? 'active' : ''} onClick={() => go(id)}>{title}</button>)}</nav>
      <button className="topbar-auth" onClick={signedIn ? signOut : () => go('login')}>{signedIn ? 'Sign out' : 'Sign in / Sign up'}</button>
      <a className="github" href={GITHUB} target="_blank" rel="noreferrer">View source <span aria-hidden="true">↗</span></a>
    </header>}
    <main>
      {page === 'home' && <>
        <section className="hero"><div className="hero-copy"><h1>Every agent action, under control.</h1><p>One security gateway for your agents and their tools. Enforce policy, protect data, approve sensitive actions, and keep evidence you can inspect.</p><div className="hero-actions"><button className="primary" onClick={() => go('playground')}>Watch the live demo <span>↗</span></button></div></div></section>
        <section className="section network-section"><Label>FROM REQUEST TO RECORD</Label><h2>One boundary for every agent action.</h2><p>Identity, policy, execution, and evidence work together at the point where an agent calls a tool.</p><div className="hero-visual"><div className="visual-orbit orbit-one" /><div className="visual-orbit orbit-two" /><div className="visual-core"><span>AGENT</span><span className="core-line" /><span>TOOL</span></div><div className="visual-caption">ONE BOUNDARY. EVERY ACTION.</div><div className="hero-panel"><div className="panel-top"><span className="dots">● ● ●</span><span>EXECUTION TRACE</span><span>01 / 04</span></div><div className="trace-line"><b>01</b><span>Agent requested <strong>read_status</strong></span><i>REQUEST</i></div><div className="trace-line"><b>02</b><span>Policy evaluated · version 3</span><i className="green">ALLOW</i></div><div className="trace-line"><b>03</b><span>Downstream response sanitized</span><i className="green">SAFE</i></div><div className="trace-line"><b>04</b><span>Outcome added to ledger</span><i>RECORDED</i></div><div className="panel-foot">ILLUSTRATIVE TRACE <span>NO LIVE EXECUTION</span></div></div></div><div className="platform-strip" aria-label="AegisTrace platform capabilities"><strong>Identity</strong><i>→</i><strong>Policy</strong><i>→</i><strong>Execution</strong><i>→</i><strong>Evidence</strong></div></section>
        <section className="section"><Label>WHY AEGISTRACE</Label><h2>Security at the point of action.</h2><div className="grid three"><Card><span className="icon">◇</span><h3>Enforce</h3><p>Deny by default, apply versioned policy, and bound calls by rate, concurrency, and run budget.</p></Card><Card><span className="icon">⌁</span><h3>Protect</h3><p>Block sensitive arguments before dispatch and redact inspectable downstream responses.</p></Card><Card><span className="icon">◎</span><h3>Understand</h3><p>Inspect a tamper-evident ledger, replay recorded events, and compare evaluation outcomes.</p></Card></div></section>
        <section className="section dark-band"><div><Label>OPEN SOURCE INFRASTRUCTURE</Label><h2>Built for a real integration path.</h2><p>Java owns the gateway and authorization boundary. Python handles offline replay and evaluation. PostgreSQL holds the execution record.</p></div><button className="secondary" onClick={() => go('architecture')}>Explore architecture →</button></section>
      </>}
      {page === 'playground' && <Playground busy={busy} startGuest={startGuest} scenario={scenario} />}
      {page === 'console' && !authLoaded && <section className="section page"><p>Loading your workspace…</p></section>}
      {authLoaded && (page === 'login' || (page === 'console' && googleEnabled && !signedIn && !manualMode))
        && <LoginPage enabled={googleEnabled} onAuthenticated={refreshHostedSession}
          onManual={() => { setManualMode(true); go('console') }} onDemo={() => go('playground')} />}
      {page === 'connect' && <section className="section page connect-page">
        <Label>AGENT SETUP</Label>
        <h1>Connect your agent.</h1>
        <p className="intro">Choose where AegisTrace runs, install the connector, and configure your MCP client. Local and hosted gateways have different setup requirements.</p>
        <AgentSetup connected={Boolean(workspace)} hostedLoginEnabled={googleEnabled} onOpenConsole={() => go('console')} />
      </section>}
      {page === 'architecture' && <section className="hero architecture-page">
        <div className="architecture-page-heading"><Label>ARCHITECTURE</Label><h1>How AegisTrace Works</h1></div>
        <div className="architecture-diagram" role="group" aria-label="AI agent requests pass through the AegisTrace gateway to an authorized tool. Decisions are recorded for offline review and replay.">
          <article className="architecture-actor architecture-agent">
            <svg viewBox="0 0 24 24" aria-hidden="true"><path d="M12 3v3m-4 1h8a3 3 0 0 1 3 3v7H5v-7a3 3 0 0 1 3-3Z" /><path d="M9 11h.01M15 11h.01M9 17v2m6-2v2M5 13H3m18 0h-2" /></svg>
            <div><strong>AI Agent</strong><p>Requests a tool action</p></div>
          </article>
          <span className="architecture-arrow architecture-agent-arrow" aria-hidden="true" />
          <article className="architecture-gateway">
            <h2>AegisTrace Gateway</h2>
            <p>Identity · Policy · Approval</p>
            <p>Data Protection · Budgets</p>
            <span>Allow only what meets the rules</span>
          </article>
          <span className="architecture-arrow architecture-tool-arrow" aria-hidden="true" />
          <article className="architecture-actor architecture-tool">
            <svg viewBox="0 0 24 24" aria-hidden="true"><path d="M14.7 6.3a5 5 0 0 0-6.4 6.4L3 18l3 3 5.3-5.3a5 5 0 0 0 6.4-6.4L14 13l-3-3 3.7-3.7Z" /></svg>
            <div><strong>Authorized Tool</strong><p>Runs only if allowed</p></div>
          </article>
          <span className="architecture-arrow architecture-record-arrow" aria-hidden="true" />
          <div className="architecture-evidence-flow">
            <article className="architecture-evidence">
              <h2>Recorded Evidence</h2>
              <p>Inspect · Verify · Replay offline</p>
            </article>
            <span className="architecture-arrow architecture-ledger-arrow" aria-hidden="true" />
            <article className="architecture-actor architecture-ledger">
              <div><strong>Ledger + Offline Replay</strong><p>PostgreSQL · Python · no live calls</p></div>
            </article>
          </div>
        </div>
      </section>}
      {page === 'docs' && <div className="docs-shell">
        <aside className="docs-sidebar" aria-label="Documentation navigation">
          <label className="docs-search">
            <svg viewBox="0 0 24 24" aria-hidden="true"><circle cx="10.8" cy="10.8" r="6.8" /><path d="m16 16 5 5" /></svg>
            <input type="search" value={docsSearch} onChange={event => setDocsSearch(event.target.value)} placeholder="Filter docs" aria-label="Filter documentation links" />
          </label>
          <nav>
            {visibleDocGroups.map(group => <div className="docs-sidebar-group" key={group.title}>
              <small>{group.title}</small>
              {group.topics.map(topic => <button className={activeDocTarget === topic.target ? 'active' : ''} aria-current={activeDocTarget === topic.target ? 'location' : undefined} key={topic.title} onClick={() => goToDocsTarget(topic.target)}>{topic.title}</button>)}
            </div>)}
            {visibleDocGroups.length === 0 && <p className="docs-sidebar-empty">No matching pages.</p>}
            <div className="docs-sidebar-group"><small>DEVELOPER TOOLS</small><a href={GITHUB + '#readme'} target="_blank" rel="noreferrer">API guide ↗</a></div>
          </nav>
        </aside>

        <div className="docs-main">
          <header className="docs-intro" id="docs-overview">
            <Label>AEGISTRACE DOCS</Label>
            <h1>AegisTrace Developer Docs</h1>
            <p>Learn how to start AegisTrace, keep tools safe, and review what happened.</p>
            <button className="primary docs-get-started" onClick={() => goToDocsTarget('docs-quickstart')}>Get started</button>
          </header>

          <section className="docs-primitives">
            <h2>What do you want to do?</h2>
            <div className="docs-tabs" role="tablist" aria-label="Documentation topics">
              <button role="tab" aria-selected={docsTab === 'start'} onClick={() => setDocsTab('start')}>Get started</button>
              <button role="tab" aria-selected={docsTab === 'protect'} onClick={() => setDocsTab('protect')}>Keep tools safe</button>
              <button role="tab" aria-selected={docsTab === 'review'} onClick={() => setDocsTab('review')}>Review activity</button>
            </div>
            <div className="docs-tabpanel" role="tabpanel">
              <span>{docsTab === 'start' ? 'QUICKSTART' : docsTab === 'protect' ? 'TOOL SAFETY' : 'ACTIVITY'}</span>
              <h3>{activeDocsTab.title}</h3>
              <p>{activeDocsTab.description}</p>
              {docsTab === 'start' ? <Terminal command={activeDocsTab.command} /> : <Code>{activeDocsTab.command}</Code>}
              <button className="docs-panel-link" onClick={() => goToDocsTarget(activeDocsTab.target)}>Read this guide <span>→</span></button>
            </div>
          </section>

          <section className="docs-detail" id="docs-quickstart">
            <div className="docs-section-heading"><div><Label>QUICKSTART</Label><h2>Connect in three steps.</h2></div></div>
            <div className="docs-steps">
              <Card id="docs-step-run"><small>01 / LOCAL GATEWAY</small><h3>Start AegisTrace</h3><p>From an AegisTrace source checkout, start the local stack with Docker Compose. Hosted users can skip this step and open Connect.</p><Terminal command="npx -y aegistrace-mcp local up --source ." /></Card>
              <Card id="docs-step-tenant"><small>02 / WORKSPACE</small><h3>Create a workspace</h3><p>Create your workspace. Save the administrator token from the response.</p><Terminal command={'curl -X POST http://localhost:8080/api/v1/tenants \\\n  -H "Authorization: Bearer $AEGISTRACE_BOOTSTRAP_TOKEN" \\\n  -H "Content-Type: application/json" \\\n  -d \'{"slug":"demo","name":"Demo","adminName":"Admin"}\''} /></Card>
              <Card id="docs-step-policy"><small>03 / ALLOW A TOOL</small><h3>Publish a rule</h3><p>Use this example rule to allow the demo status tool.</p><Code>{policy}</Code><p>Send it to <code>POST /api/v1/policies/workspaces/{'{workspaceId}'}/versions</code>.</p></Card>
            </div>
            <p className="docs-next-step">Then open Connect for local or hosted instructions. Use the Workspace Console to issue an agent credential, register MCP servers, and publish a policy.</p>
            <button className="docs-panel-link" onClick={() => go('connect')}>Open Connect guide <span>→</span></button>
          </section>

          <section className="docs-detail" id="docs-security">
            <div className="docs-section-heading"><div><Label>KEEP TOOLS SAFE</Label><h2>Simple rules, before tools run.</h2></div></div>
            <div className="grid three docs-detail-grid">
              <Card><h3>Know who is asking</h3><p>Give each agent or person a workspace role. AegisTrace checks it before a tool call.</p></Card>
              <Card><h3>Choose what is allowed</h3><p>Write rules for which tools each role can use. Send sensitive actions for approval.</p></Card>
              <Card><h3>Protect private data</h3><p>Block unsafe inputs and remove sensitive values from tool responses.</p></Card>
            </div>
          </section>

          <section className="docs-detail" id="docs-evidence">
            <div className="docs-section-heading"><div><Label>REVIEW ACTIVITY</Label><h2>See what happened.</h2></div></div>
            <div className="grid three docs-detail-grid">
              <Card><h3>Activity log</h3><p>See which tool was requested and whether it was allowed, blocked, or changed.</p></Card>
              <Card><h3>Replay a past run</h3><p>Review saved events later. Replay does not call the tools again.</p></Card>
              <Card><h3>Test your setup</h3><p>Compare what happened with what your rules should allow or block.</p></Card>
            </div>
          </section>
          <a className="docs-api-link" href={GITHUB + '#readme'} target="_blank" rel="noreferrer">Need the full API guide? View it on GitHub ↗</a>
        </div>
      </div>}
      {page === 'benchmarks' && <section className="section page"><Label>BENCHMARKS & EVIDENCE</Label><h1>Measurements need provenance.</h1><p className="intro">These results came from an isolated Compose stack on a shared local host. Raw requests, observations, environment settings, and reproduction commands are in the repository.</p><div className="grid three"><Card><strong className="big">50k</strong><h3>Gateway requests</h3><p>500 concurrent workers; 314.97 requests/second and zero recorded request errors.</p></Card><Card><strong className="big">8.37s</strong><h3>Gateway p99</h3><p>The direct demo server p99 was 6.84s. The difference includes auth, database, policy, ledger, and proxy work.</p></Card><Card><strong className="big">270/270</strong><h3>Controlled cases</h3><p>Nine synthetic security categories matched expectations, including 90 benign controls.</p></Card></div><div className="notice">These deterministic demo results do not establish production capacity or broad security. Prompt injection cases measure blocked follow-up tool calls, not prompt detection.</div><a className="text-button" href={GITHUB + '/tree/main/benchmarks/results'} target="_blank" rel="noreferrer">Inspect raw results and methods ↗</a></section>}
      {page === 'console' && authLoaded && (!googleEnabled || signedIn || manualMode) && <section className="section page"><Label>WORKSPACE CONSOLE</Label><h1>{signedIn ? 'Your private workspace.' : 'Manage your workspace.'}</h1><p className="intro">{signedIn ? 'Issue an agent credential, connect approved tools, and publish the policy that controls their calls.' : 'Connect with a workspace administrator credential to manage identities, tools, policies, approvals, and activity.'}</p>{signedIn ? <div className="console-signed-in"><span>Signed in as <strong>{hostedSession.email}</strong></span><button className="text-button" onClick={signOut}>Sign out</button></div> : <Credential token={token} setToken={setToken} />}<div className="console-actions"><button className="primary" disabled={busy} onClick={me}>{signedIn ? 'Refresh workspace' : 'Connect workspace'}</button><button className="secondary" onClick={() => go('connect')}>Connect an agent</button><button className="secondary" disabled={busy} onClick={() => requireToken() && call('/api/v1/approvals')}>Approval inbox</button><button className="secondary" disabled={busy} onClick={() => requireToken() && call('/api/v1/ledger/verify')}>Verify ledger</button><button className="secondary" disabled={busy} onClick={() => scenario('trace')}>Trace explorer</button><button className="secondary" disabled={busy} onClick={() => scenario('replay')}>Replay lab</button></div>{workspace && <Card><h3>Current identity</h3><Code>{JSON.stringify(workspace, null, 2)}</Code></Card>}<Result output={output} />{signedIn && <Card id="console-agent-credentials" className="hosted-agent-card"><h3>Generate an agent credential</h3><p>This credential belongs to your private workspace. Copy it once and set it as <code>AEGISTRACE_TOKEN</code> in your agent's environment.</p><label>Agent name<input value={agentName} onChange={event => setAgentName(event.target.value)} placeholder="my-agent" /></label><button className="primary" disabled={busy || !workspace || !agentName.trim()} onClick={issueAgentCredential}>Generate credential</button>{issuedAgent && <div className="issued-agent"><p>Credential issued. Save it now; AegisTrace stores only its hash.</p><input readOnly value={issuedAgent.token} aria-label="New agent credential" onFocus={event => event.target.select()} /><button className="secondary" onClick={() => navigator.clipboard.writeText(issuedAgent.token)}>Copy credential</button><p>Then add this MCP connection to your agent:</p><Code>{JSON.stringify({ mcpServers: { aegistrace: { command: 'npx', args: ['-y', 'aegistrace-mcp', 'connect', '--url', location.origin + '/mcp'] } } }, null, 2)}</Code><p>Register a tool server and publish an allow rule before asking the agent to call it.</p></div>}<div className="hosted-revoke"><label>Credential ID to revoke<input value={credentialId} onChange={event => setCredentialId(event.target.value)} placeholder="credential UUID" /></label><button className="text-button" disabled={busy || !credentialId} onClick={() => requireToken() && call('/api/v1/credentials/' + encodeURIComponent(credentialId), { method: 'DELETE' })}>Revoke credential →</button></div></Card>}<div className="grid two">
        <Card><h3>Workspaces</h3><p>Tenant administrators can list and create workspaces.</p><button className="text-button" disabled={busy} onClick={() => requireToken() && call('/api/v1/workspaces')}>List workspaces →</button><input value={workspaceSlug} onChange={event => setWorkspaceSlug(event.target.value)} placeholder="new-workspace-slug" aria-label="Workspace slug" /><button className="text-button" disabled={busy || !workspaceSlug} onClick={() => requireToken() && call('/api/v1/workspaces', { method: 'POST', body: JSON.stringify({ slug: workspaceSlug, name: workspaceSlug }) })}>Create workspace →</button></Card>
        {!signedIn && <Card id="console-agent-credentials"><h3>Agents and credentials</h3><p>Issue a scoped credential for an agent or user. Copy the returned token once.</p><input value={memberName} onChange={event => setMemberName(event.target.value)} placeholder="principal name" aria-label="Principal name" /><select value={memberKind} onChange={event => setMemberKind(event.target.value)} aria-label="Principal kind"><option>AGENT</option><option>USER</option></select><select value={memberRole} onChange={event => setMemberRole(event.target.value)} aria-label="Workspace role"><option>DEVELOPER</option><option>SECURITY_REVIEWER</option><option>AUDITOR</option><option>ADMINISTRATOR</option></select><button className="text-button" disabled={busy || !workspace || !memberName} onClick={() => requireToken() && call('/api/v1/memberships', { method: 'POST', body: JSON.stringify({ workspaceId: workspace.workspaceId, name: memberName, kind: memberKind, role: memberRole }) })}>Issue credential →</button><input value={credentialId} onChange={event => setCredentialId(event.target.value)} placeholder="credential UUID to revoke" aria-label="Credential ID" /><button className="text-button" disabled={busy || !credentialId} onClick={() => requireToken() && call('/api/v1/credentials/' + encodeURIComponent(credentialId), { method: 'DELETE' })}>Revoke credential →</button></Card>}
        <Card id="console-policy"><h3>Policy Studio</h3><textarea value={policy} onChange={event => setPolicy(event.target.value)} aria-label="Policy YAML" /><div className="console-actions"><button className="text-button" disabled={busy} onClick={() => requireToken() && call('/api/v1/policies/validate', { method: 'POST', body: JSON.stringify({ sourceYaml: policy }) })}>Validate →</button><button className="text-button" disabled={busy || !workspace} onClick={() => requireToken() && call('/api/v1/policies/workspaces/' + workspace.workspaceId + '/versions', { method: 'POST', body: JSON.stringify({ sourceYaml: policy }) })}>Publish →</button><button className="text-button" disabled={busy || !workspace} onClick={() => requireToken() && call('/api/v1/policies/workspaces/' + workspace.workspaceId + '/versions')}>Versions →</button></div></Card>
        <McpServers authorized={Boolean(token || signedIn)} busy={busy} call={call} />
        <Card><details className="console-default-server"><summary>Default HTTP server for existing workspaces</summary><p>This existing setting exposes one server's tools without a name prefix. New servers use the named HTTP server card. Endpoint hosts must be allowlisted by the operator.</p><input value={downstreamUrl} onChange={event => setDownstreamUrl(event.target.value)} placeholder="https://approved-host.example/mcp" aria-label="Downstream MCP URL" /><div className="console-actions"><button className="text-button" disabled={busy} onClick={async () => { if (!requireToken()) return; const result = await call('/api/v1/mcp/downstream'); if (result.status === 200) setDownstreamUrl(result.body.url) }}>Current endpoint →</button><button className="text-button" disabled={busy || !downstreamUrl} onClick={() => requireToken() && call('/api/v1/mcp/downstream', { method: 'PUT', body: JSON.stringify({ url: downstreamUrl }) })}>Configure endpoint →</button></div></details></Card>
        <Card><h3>Evaluation Lab</h3><p>Fetch the 270-case plan, run it against an authorized isolated system, then paste observed results as JSON. The report is scored by the Python evaluation service.</p><button className="text-button" disabled={busy} onClick={() => requireToken() && call('/api/v1/evaluations/suite?seed=7')}>Load case plan →</button><textarea value={evaluationInput} onChange={event => setEvaluationInput(event.target.value)} aria-label="Evaluation observations JSON" placeholder='{"schemaVersion":1,"seed":7,"target":"isolated-gateway","observations":[...]}' /><button className="text-button" disabled={busy || !evaluationInput} onClick={() => { if (!requireToken()) return; try { call('/api/v1/evaluations', { method: 'POST', body: JSON.stringify(JSON.parse(evaluationInput)) }) } catch { setOutput({ error: 'Invalid JSON' }) } }}>Score observations →</button></Card>
      </div></section>}
    </main>{page !== 'login' && <footer><div><span className="footer-brand">AegisTrace</span><p>Keep every agent action in view.</p><small>© 2026 · Apache 2.0</small></div><div className="footer-links"><button onClick={() => go('playground')}>Live demo ↗</button><button onClick={() => go('docs')}>Docs ↗</button><a href={GITHUB} target="_blank" rel="noreferrer">Source on GitHub ↗</a></div></footer>}
  </div>
}

function AgentSetup({ connected, hostedLoginEnabled, onOpenConsole }) {
  const localOrigin = ['localhost', '127.0.0.1'].includes(location.hostname)
  const hostedUrl = location.protocol === 'https:' ? location.origin + '/mcp' : ''
  const [mode, setMode] = useState(localOrigin ? 'local' : 'hosted')
  const [gatewayUrl, setGatewayUrl] = useState(localOrigin ? 'http://localhost:3000/mcp' : hostedUrl)
  const [localConfigPath, setLocalConfigPath] = useState('')
  const endpoint = gatewayUrl.trim()
  let validEndpoint = false
  try {
    const parsed = new URL(endpoint)
    validEndpoint = parsed.pathname.endsWith('/mcp') && !parsed.search && !parsed.hash
      && (mode === 'hosted'
        ? parsed.protocol === 'https:'
        : parsed.protocol === 'http:' && ['localhost', '127.0.0.1'].includes(parsed.hostname))
  } catch { /* Wait for a complete URL. */ }
  const args = ['-y', 'aegistrace-mcp', 'connect', '--url',
    endpoint || (mode === 'local' ? 'http://localhost:3000/mcp' : 'https://your-gateway.example/mcp')]
  if (localConfigPath.trim()) args.push('--config', localConfigPath.trim())
  const agentConfig = JSON.stringify({ mcpServers: { aegistrace: { command: 'npx', args } } }, null, 2)

  function choose(next) {
    setMode(next)
    setGatewayUrl(next === 'local' ? 'http://localhost:3000/mcp' : hostedUrl)
  }

  return <section className="setup-panel" aria-labelledby="setup-title">
    <div className="setup-heading"><div><Label>CONNECT AN AGENT</Label><h2 id="setup-title">Choose a gateway deployment.</h2><p>Both options use the same npm connector. Choose one to see its requirements and connection settings.</p></div><span className="setup-status">{connected ? 'Admin workspace connected' : 'Agent credential required'}</span></div>
    <div className="setup-mode" role="group" aria-label="Choose a gateway deployment">
      <button type="button" aria-pressed={mode === 'local'} onClick={() => choose('local')}><small>LOCAL · SELF-HOSTED</small><strong>Run on your machine</strong><span>Requires Docker and an AegisTrace source checkout.</span></button>
      <button type="button" aria-pressed={mode === 'hosted'} onClick={() => choose('hosted')}><small>HOSTED</small><strong>Use a deployed gateway</strong><span>Requires an HTTPS MCP URL from your operator.</span></button>
    </div>
    <div className="setup-columns">
      <div className="setup-step setup-instructions">
        <div className="setup-step-heading"><span className="setup-step-number">01</span><div><small>STEP 1 · GATEWAY</small><h3>{mode === 'local' ? 'Start AegisTrace locally' : 'Use your hosted AegisTrace gateway'}</h3></div></div>
        <Label>{mode === 'local' ? 'LOCAL GATEWAY' : 'HOSTED GATEWAY'}</Label>
        {mode === 'local' ? <>
          <p>From the root of an AegisTrace source checkout, run this command. Docker Compose starts the gateway and supporting services; first run creates local secrets.</p>
          <Terminal command="npx -y aegistrace-mcp local up --source ." />
          <p className="setup-hint">The local MCP URL is <code>http://localhost:3000/mcp</code> by default. Docker and the AegisTrace source checkout are required.</p>
        </> : <>
          <p>{hostedLoginEnabled ? 'Sign in with Google, then generate an agent credential in your private workspace. No local Docker stack or source checkout is needed.' : 'Your operator must deploy AegisTrace and provide its HTTPS MCP URL. No local Docker stack or source checkout is needed.'}</p>
          <p className="setup-hint">Enter the hosted gateway URL in the connection settings. It must end in <code>/mcp</code> and use HTTPS.</p>
        </>}
      </div>
      <div className="setup-config">
        <div className="setup-step-heading"><span className="setup-step-number">02</span><div><small>STEP 2 · CONNECT</small><h3>Configure your agent</h3></div></div>
        <p>The MCP client uses <code>npx</code> to download the connector when it starts. No separate npm install is needed.</p>
        <label>{mode === 'local' ? 'Local gateway MCP URL' : 'Hosted gateway MCP URL'}<input type="url" value={gatewayUrl} onChange={event => setGatewayUrl(event.target.value)} aria-invalid={gatewayUrl && !validEndpoint ? 'true' : undefined} placeholder={mode === 'local' ? 'http://localhost:3000/mcp' : 'https://your-gateway.example/mcp'} /></label>
        {!validEndpoint && <p className="setup-validation" role="alert">{mode === 'local' ? 'Use an HTTP localhost URL ending in /mcp.' : 'Use an HTTPS URL ending in /mcp.'}</p>}
        <label>Local npx server config file <span>(optional)</span><input value={localConfigPath} onChange={event => setLocalConfigPath(event.target.value)} placeholder="/absolute/path/local-servers.json" /></label>
        <p>Use this configuration in your MCP client. Keep the agent token in its environment as <code>AEGISTRACE_TOKEN</code>; do not put it in this JSON.</p>
        <Code>{agentConfig}</Code>
        <details className="setup-local-example"><summary>Example local npx server file</summary><p>Save this on the agent's computer and enter its absolute path above. The tool runs there after the gateway authorizes its call.</p><Code>{JSON.stringify({ servers: [{ name: 'filesystem', command: 'npx', args: ['-y', '@modelcontextprotocol/server-filesystem', '/allowed/path'] }] }, null, 2)}</Code></details>
      </div>
    </div>
    <div className="setup-next-steps">
      <div className="setup-finish-copy"><div className="setup-step-heading"><span className="setup-step-number">03</span><div><small>STEP 3 · AUTHORIZE</small><h3>Issue credentials and allow tools</h3></div></div><p>{mode === 'hosted' && hostedLoginEnabled ? 'Sign in with Google in Console. AegisTrace creates your private workspace on first sign-in. Generate an AGENT credential, register MCP servers, and publish policies for their tools.' : 'In Console, connect with a workspace administrator credential, issue an AGENT credential, register MCP servers, and publish policies for their tools.'}</p><p>Configure <code>AEGISTRACE_TOKEN</code> in the agent process or secret manager. Remove direct MCP server entries so calls are routed through AegisTrace.</p></div>
      <button className="primary" type="button" onClick={onOpenConsole}>Open Workspace Console <span>→</span></button>
    </div>
    <div className="setup-verify">
      <div><Label>STEP 4 · VERIFY</Label><h3>Confirm the agent can see AegisTrace tools</h3><p>Restart or reconnect your MCP client, then ask your agent:</p></div>
      <Code>List the tools available through AegisTrace.</Code>
    </div>
  </section>
}

function Credential({ token, setToken }) { return <label className="credential">Workspace credential <input type="password" autoComplete="off" value={token} onChange={event => setToken(event.target.value)} placeholder="Paste an authorized workspace token" /><span>Stored only in this browser tab's memory.</span></label> }
function Result({ output }) { return output && <Card className="result"><div className="card-head"><h3>Response</h3><span className="tag">{output.status ?? 'ERROR'}</span></div><Code>{JSON.stringify(output.body ?? output.error, null, 2)}</Code></Card> }
