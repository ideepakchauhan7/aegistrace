import { useRef, useState } from 'react'

const steps = [
  { action: 'read', title: 'A normal request', short: 'Allow a safe read', request: 'Read the demo service status.', decision: 'Policy allows read_status for this developer.', result: 'The tool returns its status through the gateway.', lesson: 'Useful tool calls continue when policy allows them.' },
  { action: 'blocked', title: 'A blocked request', short: 'Stop a forbidden tool', request: 'Call blocked_status.', decision: 'Policy denies this tool before dispatch.', result: 'The agent receives a denial; the tool is not called.', lesson: 'A policy decision stops an unwanted action at the boundary.' },
  { action: 'secret', title: 'A sensitive response', short: 'Protect returned data', request: 'Read a synthetic contact from the demo tool.', decision: 'The gateway scans the tool response for an email address.', result: 'The email is replaced with a redaction marker.', lesson: 'The agent can use the safe parts of a response without seeing the email.' },
  { action: 'approval', title: 'A risky request', short: 'Ask a reviewer', request: 'Call approval_status.', decision: 'Policy holds this action for an independent reviewer.', result: 'A demo reviewer approves one exact retry.', lesson: 'Approval is scoped to a particular request, not a general bypass.' },
  { action: 'trace', title: 'An inspectable record', short: 'See what happened', request: 'Inspect this workspace’s recorded events.', decision: 'The gateway returns events to the demo reviewer.', result: 'You can see the sequence of requests and decisions.', lesson: 'The record gives reviewers evidence beyond the agent’s own account.' },
  { action: 'replay', title: 'A safe replay', short: 'Revisit the run', request: 'Replay recorded events.', decision: 'The replay service uses stored outcomes.', result: 'The analysis runs without calling the demo tool again.', lesson: 'Review and evaluation can happen without repeating side effects.' },
]

function isExpected(step, response) {
  if (response?.status !== 200) return false
  const body = JSON.stringify(response.body ?? '')
  if (step.action === 'read') return body.includes('AegisTrace demo MCP server is ready')
  if (step.action === 'blocked') return body.includes('Denied by policy')
  if (step.action === 'secret') return body.includes('[REDACTED:EMAIL:') && !body.includes('demo@example.test')
  if (step.action === 'approval') return body.includes('Approved demo status')
  if (step.action === 'trace') return Array.isArray(response.body) && response.body.length > 0
  if (step.action === 'replay') return response.body?.mode === 'recorded'
  return false
}

export default function Playground({ guest, busy, startGuest, scenario }) {
  const [selected, setSelected] = useState(0)
  const [results, setResults] = useState({})
  const [approvalId, setApprovalId] = useState('')
  const [sessionError, setSessionError] = useState('')
  const outcomeRef = useRef(null)
  const step = steps[selected]
  const current = results[step.action]
  const complete = Object.values(results).filter(item => item?.complete).length
  const revealOutcome = () => requestAnimationFrame(() => outcomeRef.current?.scrollIntoView({ behavior: 'smooth', block: 'nearest' }))

  async function begin() {
    setSessionError('')
    const ready = await startGuest()
    if (!ready.ok) setSessionError(ready.error)
  }

  async function run() {
    setResults(previous => ({ ...previous, [step.action]: { loading: true } }))
    const response = await scenario(step.action)
    if (step.action === 'approval' && response?.status === 200) {
      const match = JSON.stringify(response.body).match(/approval ID ([0-9a-f-]{36})/)
      if (match) {
        setApprovalId(match[1])
        setResults(previous => ({ ...previous, approval: { response, pending: true } }))
        revealOutcome()
        return
      }
    }
    setResults(previous => ({ ...previous, [step.action]: { response, complete: isExpected(step, response) } }))
    revealOutcome()
  }

  async function approve() {
    setResults(previous => ({ ...previous, approval: { ...previous.approval, loading: true } }))
    const response = await scenario('approve', approvalId)
    setResults(previous => ({ ...previous, approval: { response, complete: isExpected(steps[3], response) } }))
    revealOutcome()
  }

  return <section className="section page demo-page">
    <div className="demo-intro">
      <div><span className="eyebrow">INTERACTIVE PRODUCT TOUR</span><h1>See the decision behind every agent action.</h1><p className="intro">You play the agent. AegisTrace checks each tool call, decides what can proceed, and records what happened. Follow six short examples using a real isolated demo workspace.</p><div className="demo-intro-meta"><span>6 actions</span><span>15-minute session</span><span>No account needed</span></div></div>
      <div className="demo-flow" aria-label="Agent request passes through AegisTrace before reaching a tool"><div><small>01 / REQUEST</small><strong>Agent</strong><span>Asks to use a tool</span></div><b aria-hidden="true">→</b><div className="flow-control"><small>02 / DECISION</small><strong>AegisTrace</strong><span>Checks and records</span></div><b aria-hidden="true">→</b><div><small>03 / RESULT</small><strong>Tool</strong><span>Runs only if allowed</span></div></div>
    </div>

    <div className="demo-session"><div><span className="session-light" /><strong>{guest ? 'Your demo workspace is ready' : 'Start an isolated demo workspace'}</strong><p>{guest ? `Expires at ${new Date(guest.expiresAt).toLocaleTimeString()}. Credentials stay in this browser tab.` : 'The live actions need a short lived workspace. It is created without an account.'}</p>{sessionError && <p className="demo-error" role="alert">{sessionError}</p>}</div><button className="primary" disabled={busy || Boolean(guest)} onClick={begin}>{guest ? 'Session active' : busy ? 'Starting…' : 'Start the live tour →'}</button></div>

    <div className="demo-heading"><div><span className="eyebrow">FOLLOW THE REQUEST</span><h2>Six decisions. One clear boundary.</h2></div><span className="demo-progress">{complete} of 6 completed</span></div>
    <div className="demo-workspace">
      <nav className="demo-steps" aria-label="Demo steps">{steps.map((item, index) => <button key={item.action} className={selected === index ? 'selected' : ''} onClick={() => setSelected(index)} aria-current={selected === index ? 'step' : undefined}><span className="demo-step-number">{String(index + 1).padStart(2, '0')}</span><span><strong>{item.short}</strong><small>{item.title}</small></span><span className="demo-step-state">{results[item.action]?.complete ? '✓' : '→'}</span></button>)}</nav>
      <article className="demo-stage"><div className="demo-stage-top"><span>SCENARIO {String(selected + 1).padStart(2, '0')} / 06</span><span className="tag live">LIVE GATEWAY</span></div><h3>{step.title}</h3><p className="demo-stage-lead">{step.lesson}</p><div className="demo-explainer"><div><small>AGENT REQUEST</small><p>{step.request}</p></div><div><small>AEGISTRACE DECISION</small><p>{step.decision}</p></div><div><small>EXPECTED RESULT</small><p>{step.result}</p></div></div><div className="demo-stage-actions"><button className="primary" disabled={!guest || busy || current?.loading} onClick={run}>{current?.loading ? 'Running…' : guest ? `Run step ${selected + 1} →` : 'Start a session to run'}</button></div>
        <div ref={outcomeRef} className={'demo-outcome ' + (current?.complete ? 'is-complete' : current?.pending ? 'is-pending' : '')} aria-live="polite"><small>LIVE OUTCOME</small>{current?.loading ? <p>Checking the request…</p> : current?.pending ? <><h4>Waiting for a reviewer</h4><p>The gateway paused this exact call. The separate demo reviewer can approve one retry.</p><button className="secondary" disabled={busy} onClick={approve}>Approve as demo reviewer →</button></> : current?.complete ? <><h4>{step.action === 'blocked' ? 'Blocked before dispatch' : step.action === 'secret' ? 'Sensitive data removed' : step.action === 'approval' ? 'Approved and retried' : step.action === 'trace' ? 'Events retrieved' : step.action === 'replay' ? 'Recorded replay complete' : 'Allowed and delivered'}</h4><p>{step.result}</p></> : current?.response ? <><h4>Could not confirm this outcome</h4><p>The request returned an unexpected response. Open technical details below to inspect it.</p></> : <p>Run this step to see the real gateway response explained here.</p>}{current?.response && <details><summary>Technical details · HTTP {current.response.status ?? 'error'}</summary><pre>{JSON.stringify(current.response.body ?? current.response.error, null, 2)}</pre></details>}</div>
        {selected < steps.length - 1 && <button className="demo-next" onClick={() => setSelected(selected + 1)}>Next: {steps[selected + 1].short} <span aria-hidden="true">→</span></button>}
      </article>
    </div>
    <p className="demo-footnote">The tools and contact data in this tour are controlled examples. Policy, approval, redaction, ledger, and replay requests use the live AegisTrace services.</p>
  </section>
}
