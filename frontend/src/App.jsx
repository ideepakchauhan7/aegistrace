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
    function syncPageFromHash() {
      setPage(location.hash.slice(1) || 'home')
    }
    window.addEventListener('hashchange', syncPageFromHash)
    return () => window.removeEventListener('hashchange', syncPageFromHash)
  }, [])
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
  const manualConnected = Boolean(token && workspace && !signedIn)
  const consoleAuthorized = signedIn || manualConnected
  const googleEnabled = Boolean(hostedSession?.googleEnabled)
  async function refreshHostedSession() {
    const response = await fetch('/api/v1/auth/session', { credentials: 'same-origin' })
    const session = await response.json()
    setHostedSession(session)
    if (session.authenticated) {
      setToken('')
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
      const result = { status: response.status, body, path }
      if (showOutput) setOutput(result)
      return result
    } catch (error) {
      const result = { error: error.message, path }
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
  function requireToken() { if (consoleAuthorized) return true; setOutput({ error: 'Sign in to manage your workspace.' }); return false }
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
    if (!signedIn && !token) { setOutput({ error: 'Sign in to manage your workspace.' }); return }
    const result = await call('/api/v1/me')
    if (result.status === 200) setWorkspace(result.body)
  }
  async function issueAgentCredential() {
    if (!workspace || !agentName.trim()) return
    const result = await call('/api/v1/memberships', { method: 'POST',
      body: JSON.stringify({ workspaceId: workspace.workspaceId, name: agentName.trim(),
        kind: 'AGENT', role: 'DEVELOPER' }) }, signedIn ? '' : token, false)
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
    setToken('')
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
      <a className="github" href={GITHUB} target="_blank" rel="noreferrer">View source <span aria-hidden="true">↗</span></a>
      <button className="topbar-auth" onClick={signedIn ? signOut : () => go('login')}>{signedIn ? 'Sign out' : 'Sign in / Sign up'}</button>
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
      {page === 'login'
        && <LoginPage enabled={!authLoaded || googleEnabled} onAuthenticated={refreshHostedSession} />}
      {page === 'connect' && <section className="section page connect-page">
        <Label>GET CONNECTED</Label>
        <h1>Connect your AI agent.</h1>
        <p className="intro">Choose how you want to use AegisTrace, then follow the steps below. You can start online or run it on your own computer.</p>
        <AgentSetup connected={Boolean(workspace)} hostedLoginEnabled={googleEnabled} onOpenConsole={() => go('console')} />
      </section>}
      {page === 'architecture' && <section className="hero architecture-page">
        <div className="architecture-page-heading"><Label>ARCHITECTURE</Label><h1>How AegisTrace Works</h1><p>One MCP connection for the agent. Every routed tool call crosses a gateway decision before it runs.</p></div>
        <div className="architecture-map" role="group" aria-label="Agent to MCP connector to AegisTrace gateway. The gateway runs hosted HTTP tools; the connector runs local stdio tools only after gateway authorization. Results return through the gateway for protection and recording.">
          <div className="architecture-main-flow">
            <article className="architecture-node"><span className="architecture-step">01 · REQUEST</span><h2>AI agent</h2><p>Calls a tool through one MCP connection.</p></article>
            <span className="architecture-flow-arrow" aria-hidden="true">→</span>
            <article className="architecture-node"><span className="architecture-step">02 · ROUTE</span><h2>MCP connector</h2><p>Presents hosted and optional local tools to the agent.</p></article>
            <span className="architecture-flow-arrow" aria-hidden="true">→</span>
            <article className="architecture-node architecture-node-gateway"><span className="architecture-step">03 · DECIDE</span><h2>AegisTrace gateway</h2><p>Checks identity, policy, approval, data protection, and budgets.</p></article>
          </div>
          <div className="architecture-tool-paths">
            <article className="architecture-path"><span className="architecture-step">HOSTED TOOL PATH</span><h3>HTTP MCP servers</h3><p>The gateway invokes an approved server, protects the response, and records the outcome.</p></article>
            <article className="architecture-path"><span className="architecture-step">LOCAL TOOL PATH</span><h3>Local stdio MCP servers</h3><p>The connector runs a local tool only after gateway authorization, then sends its result back for protection and recording.</p></article>
          </div>
          <div className="architecture-infrastructure">
            <article><span className="architecture-step">HOSTED ACCESS</span><h3>Cloudflare Worker → Azure gateway</h3><p>The Worker serves the site and forwards API and MCP requests to the hosted gateway. Local installs connect to their own gateway.</p></article>
            <article><span className="architecture-step">EVIDENCE & ANALYSIS</span><h3>PostgreSQL ledger → Python replay</h3><p>Decisions and outcomes are recorded for inspection and verification. Offline replay and evaluation do not rerun live tools.</p></article>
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
      {page === 'console' && authLoaded && <section className="section page console-page" id="console-overview"><div className="console-layout"><aside className="console-sidebar" aria-label="Workspace console navigation"><div className="console-sidebar-heading"><span className="eyebrow">AEGISTRACE</span><strong>Workspace</strong></div><nav><div className="console-sidebar-group"><small>GET STARTED</small><button type="button" onClick={() => document.getElementById('console-overview')?.scrollIntoView({ behavior: 'smooth', block: 'start' })}>Overview</button><button type="button" onClick={() => document.getElementById('console-agent-credentials')?.scrollIntoView({ behavior: 'smooth', block: 'start' })}>Credentials</button></div><div className="console-sidebar-group"><small>CONFIGURE</small><button type="button" onClick={() => document.getElementById('console-http-servers')?.scrollIntoView({ behavior: 'smooth', block: 'start' })}>MCP servers</button><button type="button" onClick={() => document.getElementById('console-policy')?.scrollIntoView({ behavior: 'smooth', block: 'start' })}>Policy</button></div><div className="console-sidebar-group"><small>REVIEW</small><button type="button" onClick={() => document.getElementById('console-actions')?.scrollIntoView({ behavior: 'smooth', block: 'start' })}>Approvals & activity</button><button type="button" onClick={() => document.getElementById('console-evaluation')?.scrollIntoView({ behavior: 'smooth', block: 'start' })}>Evaluation</button></div></nav></aside><div className="console-content"><div className="console-overview-hero"><Label>WORKSPACE CONSOLE</Label><h1>{signedIn ? 'Your private workspace.' : 'Your agent tools, under control.'}</h1><p className="intro">{signedIn ? 'Manage your agent credentials, connected MCP servers, access policy, approvals, and activity.' : 'Explore the workspace console, then sign in or create an account to configure your agent tools.'}</p>{signedIn && <div className="console-signed-in"><span>Signed in as <strong>{hostedSession.email}</strong></span><button className="text-button" onClick={signOut}>Sign out</button></div>}{signedIn && workspace && <p className="console-workspace-meta">Workspace <code>{workspace.workspaceId}</code> · Role <strong>{workspace.role || 'Member'}</strong></p>}{signedIn && <div className="console-hero-tasks"><button type="button" onClick={() => document.getElementById('console-agent-credentials')?.scrollIntoView({ behavior: 'smooth', block: 'start' })}>Generate agent credential</button><button type="button" onClick={() => document.getElementById('console-http-servers')?.scrollIntoView({ behavior: 'smooth', block: 'start' })}>Connect MCP server</button><button type="button" onClick={() => document.getElementById('console-policy')?.scrollIntoView({ behavior: 'smooth', block: 'start' })}>Set tool policy</button></div>}</div><section className="console-feature-overview" aria-labelledby="console-feature-title">
          <div className="console-feature-heading"><Label>CONSOLE FEATURES</Label><h2 id="console-feature-title">What you can manage here</h2><p>Use your private workspace to connect agent tools and control what they can do.</p></div>
          <div className="console-feature-grid">
            <article className="console-feature-card"><span className="console-feature-number">01</span><h3>Agent credentials</h3><p>Create or revoke credentials for agents in this workspace.</p><button type="button" onClick={() => document.getElementById('console-agent-credentials')?.scrollIntoView({ behavior: 'smooth', block: 'start' })}>Manage credentials <span>→</span></button></article>
            <article className="console-feature-card"><span className="console-feature-number">02</span><h3>MCP servers</h3><p>Register hosted HTTP MCP servers and make their tools available through AegisTrace.</p><button type="button" onClick={() => document.getElementById('console-http-servers')?.scrollIntoView({ behavior: 'smooth', block: 'start' })}>Connect servers <span>→</span></button></article>
            <article className="console-feature-card"><span className="console-feature-number">03</span><h3>Tool policies</h3><p>Validate and publish versioned rules for which roles can call each tool.</p><button type="button" onClick={() => document.getElementById('console-policy')?.scrollIntoView({ behavior: 'smooth', block: 'start' })}>Open Policy Studio <span>→</span></button></article>
            <article className="console-feature-card"><span className="console-feature-number">04</span><h3>Approvals</h3><p>Review tool calls that your policy sends for a person to approve.</p><button type="button" onClick={() => document.getElementById('console-actions')?.scrollIntoView({ behavior: 'smooth', block: 'start' })}>Open approval inbox <span>→</span></button></article>
            <article className="console-feature-card"><span className="console-feature-number">05</span><h3>Activity and evidence</h3><p>Explore recorded traces, verify the ledger, and replay saved runs.</p><button type="button" onClick={() => document.getElementById('console-actions')?.scrollIntoView({ behavior: 'smooth', block: 'start' })}>Review activity <span>→</span></button></article>
            <article className="console-feature-card"><span className="console-feature-number">06</span><h3>Evaluation</h3><p>Load evaluation cases and score observed results for an isolated system.</p><button type="button" onClick={() => document.getElementById('console-evaluation')?.scrollIntoView({ behavior: 'smooth', block: 'start' })}>Open evaluation <span>→</span></button></article>
          </div>
        </section>
        {!consoleAuthorized && <div className="console-public-cta"><div><h3>Connect to your workspace</h3><p>Sign in online, or use an administrator credential from a gateway you run yourself.</p><Credential token={token} setToken={setToken} /><button className="secondary" type="button" disabled={busy || !token} onClick={me}>Connect with credential</button></div><button className="primary" onClick={() => go('login')}>Sign in / Sign up</button></div>}
        {manualConnected && <div className="console-public-cta"><p>Connected with a workspace credential on this tab.</p><button className="secondary" type="button" onClick={() => { setToken(''); setWorkspace(null); setOutput(null); setIssuedAgent(null) }}>Disconnect</button></div>}
        {consoleAuthorized && <>
        <div id="console-actions" className="console-actions"><button className="primary" disabled={busy} onClick={me}>{signedIn ? 'Refresh workspace' : 'Connect workspace'}</button><button className="secondary" onClick={() => go('connect')}>Connect an agent</button><button className="secondary" disabled={busy} onClick={() => requireToken() && call('/api/v1/approvals')}>Approval inbox</button><button className="secondary" disabled={busy} onClick={() => requireToken() && call('/api/v1/ledger/verify')}>Verify ledger</button><button className="secondary" disabled={busy} onClick={() => scenario('trace')}>Trace explorer</button><button className="secondary" disabled={busy} onClick={() => scenario('replay')}>Replay lab</button></div>{workspace && <Card className="console-identity"><h3>Workspace identity</h3><p>You are connected to <strong>{workspace.workspaceName || workspace.name || 'your workspace'}</strong>. Workspace ID: <code>{workspace.workspaceId}</code></p></Card>}<Result output={output} />{consoleAuthorized && <Card id="console-agent-credentials" className="hosted-agent-card"><h3>Generate an agent credential</h3><p>This credential belongs to your private workspace. Copy it once and set it as <code>AEGISTRACE_TOKEN</code> in your agent's environment.</p><label>Agent name<input value={agentName} onChange={event => setAgentName(event.target.value)} placeholder="my-agent" /></label><button className="primary" disabled={busy || !workspace || !agentName.trim()} onClick={issueAgentCredential}>Generate credential</button>{issuedAgent && <div className="issued-agent"><p>Credential issued. Save it now; AegisTrace stores only its hash.</p><input readOnly value={issuedAgent.token} aria-label="New agent credential" onFocus={event => event.target.select()} /><button className="secondary" onClick={() => navigator.clipboard.writeText(issuedAgent.token)}>Copy credential</button><p>Then add this MCP connection to your agent:</p><Code>{JSON.stringify({ mcpServers: { aegistrace: { command: 'npx', args: ['-y', 'aegistrace-mcp', 'connect', '--url', location.origin + '/mcp'] } } }, null, 2)}</Code><p>Register a tool server and publish an allow rule before asking the agent to call it.</p></div>}<div className="hosted-revoke"><label>Credential ID to revoke<input value={credentialId} onChange={event => setCredentialId(event.target.value)} placeholder="credential UUID" /></label><button className="text-button" disabled={busy || !credentialId} onClick={() => requireToken() && call('/api/v1/credentials/' + encodeURIComponent(credentialId), { method: 'DELETE' })}>Revoke credential →</button></div></Card>}<div className="grid two">
        <Card><h3>Workspaces</h3><p>Tenant administrators can list and create workspaces.</p><button className="text-button" disabled={busy} onClick={() => requireToken() && call('/api/v1/workspaces')}>List workspaces →</button><input value={workspaceSlug} onChange={event => setWorkspaceSlug(event.target.value)} placeholder="new-workspace-slug" aria-label="Workspace slug" /><button className="text-button" disabled={busy || !workspaceSlug} onClick={() => requireToken() && call('/api/v1/workspaces', { method: 'POST', body: JSON.stringify({ slug: workspaceSlug, name: workspaceSlug }) })}>Create workspace →</button></Card>
        <Card id="console-policy"><h3>Policy Studio</h3><textarea value={policy} onChange={event => setPolicy(event.target.value)} aria-label="Policy YAML" /><div className="console-actions"><button className="text-button" disabled={busy} onClick={() => requireToken() && call('/api/v1/policies/validate', { method: 'POST', body: JSON.stringify({ sourceYaml: policy }) })}>Validate →</button><button className="text-button" disabled={busy || !workspace} onClick={() => requireToken() && call('/api/v1/policies/workspaces/' + workspace.workspaceId + '/versions', { method: 'POST', body: JSON.stringify({ sourceYaml: policy }) })}>Publish →</button><button className="text-button" disabled={busy || !workspace} onClick={() => requireToken() && call('/api/v1/policies/workspaces/' + workspace.workspaceId + '/versions')}>Versions →</button></div></Card>
        <McpServers authorized={consoleAuthorized} busy={busy} call={call} />
        <Card><details className="console-default-server"><summary>Default HTTP server for existing workspaces</summary><p>This existing setting exposes one server's tools without a name prefix. New servers use the named HTTP server card. Endpoint hosts must be allowlisted by the operator.</p><input value={downstreamUrl} onChange={event => setDownstreamUrl(event.target.value)} placeholder="https://approved-host.example/mcp" aria-label="Downstream MCP URL" /><div className="console-actions"><button className="text-button" disabled={busy} onClick={async () => { if (!requireToken()) return; const result = await call('/api/v1/mcp/downstream'); if (result.status === 200) setDownstreamUrl(result.body.url) }}>Current endpoint →</button><button className="text-button" disabled={busy || !downstreamUrl} onClick={() => requireToken() && call('/api/v1/mcp/downstream', { method: 'PUT', body: JSON.stringify({ url: downstreamUrl }) })}>Configure endpoint →</button></div></details></Card>
        <Card id="console-evaluation"><h3>Evaluation Lab</h3><p>Fetch the 270-case plan, run it against an authorized isolated system, then paste observed results as JSON. The report is scored by the Python evaluation service.</p><button className="text-button" disabled={busy} onClick={() => requireToken() && call('/api/v1/evaluations/suite?seed=7')}>Load case plan →</button><textarea value={evaluationInput} onChange={event => setEvaluationInput(event.target.value)} aria-label="Evaluation observations JSON" placeholder='{"schemaVersion":1,"seed":7,"target":"isolated-gateway","observations":[...]}' /><button className="text-button" disabled={busy || !evaluationInput} onClick={() => { if (!requireToken()) return; try { call('/api/v1/evaluations', { method: 'POST', body: JSON.stringify(JSON.parse(evaluationInput)) }) } catch { setOutput({ error: 'Invalid JSON' }) } }}>Score observations →</button></Card>
      </div></>}</div></div></section>}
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
    <div className="setup-heading"><div><Label>FOUR SIMPLE STEPS</Label><h2 id="setup-title">Choose where to start.</h2><p>AegisTrace checks an agent's tool requests before the tools run. Pick the option that matches your setup.</p></div><span className="setup-status">{connected ? 'Workspace connected' : mode === 'hosted' ? 'Sign in to get started' : 'Workspace access needed'}</span></div>
    <div className="setup-mode" role="group" aria-label="Choose where AegisTrace runs">
      <button type="button" aria-pressed={mode === 'local'} onClick={() => choose('local')}><small>ON YOUR COMPUTER</small><strong>Run it yourself</strong><span>For people who want to host AegisTrace locally. You will need Docker.</span></button>
      <button type="button" aria-pressed={mode === 'hosted'} onClick={() => choose('hosted')}><small>ONLINE</small><strong>Use AegisTrace online</strong><span>Sign in to your workspace and connect your agent without running the gateway yourself.</span></button>
    </div>
    <div className="setup-columns">
      <div className="setup-step setup-instructions">
        <div className="setup-step-heading"><span className="setup-step-number">01</span><div><small>STEP 1 · GET READY</small><h3>{mode === 'local' ? 'Start AegisTrace on your computer' : 'Sign in to your workspace'}</h3></div></div>
        {mode === 'local' ? <>
          <p>Install Docker and download the AegisTrace project. Open a terminal in the project folder and run:</p>
          <Terminal command="npx -y aegistrace-mcp local up --source ." />
          <p className="setup-hint">This starts AegisTrace and its supporting services. The first run also creates local secrets for you.</p>
        </> : <>
          <p>{hostedLoginEnabled ? 'Sign in with your email and password, or create an account. AegisTrace gives you a private workspace after email verification.' : 'Ask your AegisTrace administrator for your workspace and its connection address.'}</p>
          <p className="setup-hint">You do not need Docker or a copy of the project for the online option.</p>
        </>}
      </div>
      <div className="setup-config">
        <div className="setup-step-heading"><span className="setup-step-number">02</span><div><small>STEP 2 · ADD YOUR AGENT</small><h3>Connect your agent app</h3></div></div>
        <p>Open the tool or MCP settings in your agent app. Add one AegisTrace connection there.</p>
        <details className="setup-connection-settings"><summary>Show connection settings</summary>
          <label>{mode === 'local' ? 'AegisTrace address on this computer' : 'Your AegisTrace web address'}<input type="url" value={gatewayUrl} onChange={event => setGatewayUrl(event.target.value)} aria-invalid={gatewayUrl && !validEndpoint ? 'true' : undefined} placeholder={mode === 'local' ? 'http://localhost:3000/mcp' : 'https://your-gateway.example/mcp'} /></label>
          {!validEndpoint && <p className="setup-validation" role="alert">{mode === 'local' ? 'Enter the local AegisTrace address ending in /mcp.' : 'Enter a secure web address ending in /mcp.'}</p>}
          <p>Paste this into your agent app's MCP settings. It uses the AegisTrace connector to route tool calls.</p>
          <Code>{agentConfig}</Code>
          <label>Local tool settings file <span>(optional, for tools on your computer)</span><input value={localConfigPath} onChange={event => setLocalConfigPath(event.target.value)} placeholder="/absolute/path/local-servers.json" /></label>
          <details className="setup-local-example"><summary>Example file for a local tool</summary><p>Save this on the agent's computer and enter its full path above. AegisTrace checks permission before the tool runs.</p><Code>{JSON.stringify({ servers: [{ name: 'filesystem', command: 'npx', args: ['-y', '@modelcontextprotocol/server-filesystem', '/allowed/path'] }] }, null, 2)}</Code></details>
        </details>
      </div>
    </div>
    <div className="setup-next-steps">
      <div className="setup-finish-copy"><div className="setup-step-heading"><span className="setup-step-number">03</span><div><small>STEP 3 · GIVE ACCESS</small><h3>Allow your agent to use tools</h3></div></div><p>In your workspace, create a credential for the agent, choose which tools it may use, and save the access rules.</p><p>Store the credential in the agent's environment as <code>AEGISTRACE_TOKEN</code>. Keep it out of shared settings files. Remove direct tool connections so the agent uses AegisTrace.</p></div>
      <button className="primary" type="button" onClick={onOpenConsole}>Go to my workspace <span>→</span></button>
    </div>
    <div className="setup-verify">
      <div><Label>STEP 4 · CHECK</Label><h3>Make sure it works</h3><p>Reconnect your agent app, then ask it to list the tools available through AegisTrace. If the list appears, the connection is ready.</p></div>
    </div>
  </section>
}

function Credential({ token, setToken }) { return <label className="credential">Workspace credential <input type="password" autoComplete="off" value={token} onChange={event => setToken(event.target.value)} placeholder="Paste an authorized workspace token" /><span>Kept only in this browser tab.</span></label> }
function resultItems(body) {
  if (Array.isArray(body)) return body
  if (!body || typeof body !== 'object') return null
  return [body.items, body.workspaces, body.approvals, body.events, body.versions, body.results]
    .find(Array.isArray) || null
}
function resultMessage(output, successful) {
  if (output.error) return output.error === 'Sign in to manage your workspace.'
    ? output.error : 'AegisTrace could not reach the service. Check your connection and try again.'
  if (!successful) return ({
    400: 'Check what you entered and try again.',
    401: 'Your session has expired. Sign in again.',
    403: 'You do not have permission for this action. Ask your workspace administrator.',
    404: 'The requested item could not be found.',
    409: 'This conflicts with a change already made in your workspace.',
    429: 'Too many requests. Wait a moment and try again.',
  })[output.status] || 'The service could not complete this action. Please try again shortly.'
  if (output.body?.valid === false || output.body?.verified === false) return 'The check found an issue. Ask your workspace administrator to review it.'
  if (output.body?.valid === true || output.body?.verified === true) return 'The check passed. No issue was found.'
  const items = resultItems(output.body)
  if (items) return `${items.length} ${items.length === 1 ? 'item' : 'items'} found.`
  if (output.path?.includes('/approvals')) return 'Your approval information is ready.'
  if (output.path?.includes('/policies/validate')) return 'The policy check is complete.'
  if (output.status === 204) return 'Your change was saved.'
  return 'The action completed successfully.'
}
function Result({ output }) {
  if (!output) return null
  const successful = output.status >= 200 && output.status < 300
  const items = successful ? resultItems(output.body) : null
  return <Card className={`result ${successful ? 'result-success' : 'result-error'}`} role="status"><h3>{successful ? 'Done' : 'Needs attention'}</h3><p className="result-message">{resultMessage(output, successful)}</p>{items && items.length > 0 && <ul className="result-list">{items.slice(0, 5).map((item, index) => <li key={index}>{typeof item === 'object' && item !== null ? item.name || item.title || item.toolName || item.status || `Item ${index + 1}` : `Item ${index + 1}`}</li>)}</ul>}{items && items.length > 5 && <p className="result-more">Showing the first five items.</p>}</Card>
}
