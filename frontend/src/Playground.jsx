import { useEffect, useRef, useState } from 'react'

const scenes = [
  { action: 'read', title: 'A safe request goes through', short: 'Safe request', about: 'An allowed tool request reaches the demo service.', request: 'The agent asks for a service update.', checking: 'AegisTrace checks who is asking and what they can do.', outcome: 'Allowed. The agent gets the service update.', detail: 'Useful work keeps moving when it meets the rules.', tone: 'allow' },
  { action: 'blocked', title: 'An unsafe action stops', short: 'Blocked action', about: 'A policy rule stops an unwanted tool call.', request: 'The agent tries a tool it is not allowed to use.', checking: 'AegisTrace checks the request against its policy.', outcome: 'Blocked. The tool was never called.', detail: 'The rule is enforced before an unwanted action can reach the tool.', tone: 'block' },
  { action: 'secret', title: 'Private data stays private', short: 'Protected data', about: 'Sensitive data is removed from a tool response.', request: 'The agent asks for a contact from the demo service.', checking: 'AegisTrace checks the service response for private data.', outcome: 'Protected. The email address was removed.', detail: 'The agent receives the useful response without the private email.', tone: 'protect' },
  { action: 'approval', title: 'A sensitive action waits', short: 'Approval', about: 'A separate demo reviewer checks one sensitive request.', request: 'The agent requests an action that needs approval.', checking: 'AegisTrace pauses this exact request for review.', reviewing: 'A separate demo reviewer checks this one request.', outcome: 'Approved. Only the reviewed request continues.', detail: 'Approval does not give the agent permanent permission.', tone: 'review' },
  { action: 'trace', title: 'Every decision leaves a record', short: 'Activity record', about: 'A reviewer inspects the events recorded in this demo.', request: 'A reviewer looks back at the demo activity.', checking: 'AegisTrace retrieves the recorded events.', outcome: 'Recorded. The request history is ready to inspect.', detail: 'Reviewers can see what happened without relying on the agent’s account.', tone: 'record' },
  { action: 'replay', title: 'Review without repeating actions', short: 'Replay', about: 'Stored outcomes are analyzed without running tools again.', request: 'The reviewer revisits the recorded run.', checking: 'AegisTrace analyzes stored outcomes.', outcome: 'Reviewed. The tool was not run again.', detail: 'Past decisions can be examined without repeating their effects.', tone: 'record' },
]
const sceneIcons = { read: '↗', blocked: '×', secret: '✳', approval: '◎', trace: '≡', replay: '↺' }

function confirmed(scene, response) {
  if (response?.status !== 200) return false
  const body = JSON.stringify(response.body ?? '')
  if (scene.action === 'read') return body.includes('AegisTrace demo MCP server is ready')
  if (scene.action === 'blocked') return body.includes('Denied by policy')
  if (scene.action === 'secret') return body.includes('[REDACTED:EMAIL:') && !body.includes('demo@example.test')
  if (scene.action === 'approval') return body.includes('Approved demo status')
  if (scene.action === 'trace') return Array.isArray(response.body) && response.body.length > 0
  if (scene.action === 'replay') return response.body?.mode === 'recorded'
  return false
}

const wait = ms => new Promise(resolve => setTimeout(resolve, ms))

export default function Playground({ busy, startGuest, scenario }) {
  const [running, setRunning] = useState(false)
  const [index, setIndex] = useState(0)
  const [phase, setPhase] = useState('idle')
  const [completed, setCompleted] = useState(0)
  const [prepared, setPrepared] = useState(false)
  const [error, setError] = useState('')
  const runRef = useRef(0)
  const operationRef = useRef(false)
  const sessionRef = useRef(null)
  const playerRef = useRef(null)
  useEffect(() => () => { runRef.current += 1 }, [])

  async function begin() {
    if (operationRef.current || busy) return
    operationRef.current = true
    const run = ++runRef.current
    const active = () => runRef.current === run
    const reducedMotion = window.matchMedia('(prefers-reduced-motion: reduce)').matches
    setRunning(true)
    setError('')
    setCompleted(0)
    setIndex(0)
    setPrepared(false)
    sessionRef.current = null
    setPhase('starting')
    playerRef.current?.scrollIntoView({ behavior: reducedMotion ? 'instant' : 'smooth', block: 'start' })

    try {
      const ready = await startGuest()
      if (!active()) return
      if (!ready?.ok) throw new Error(ready?.error?.includes('capacity') ? 'The public demo is busy right now.' : 'The demo is unavailable right now.')
      sessionRef.current = ready.session
      setPrepared(true)
      setPhase('overview')
    } catch (failure) {
      if (!active()) return
      setError(failure.message)
      setPhase('error')
    } finally {
      operationRef.current = false
      if (active()) setRunning(false)
    }
  }

  async function showStep(target) {
    if (operationRef.current || busy || !sessionRef.current) return
    operationRef.current = true
    const run = ++runRef.current
    const active = () => runRef.current === run
    const reducedMotion = window.matchMedia('(prefers-reduced-motion: reduce)').matches
    const step = scenes[target]
    setRunning(true)
    setError('')

    try {
      if (['request', 'checking', 'reviewing', 'result'].includes(phase)) {
        setPhase('overview')
        await wait(reducedMotion ? 0 : 750)
        if (!active()) return
      }
      setIndex(target)
      if (target < completed) {
        setPhase('result')
        return
      }

      setPhase('request')
      await wait(reducedMotion ? 30 : 1100)
      if (!active()) return
      setPhase('checking')
      let response = await scenario(step.action, undefined, sessionRef.current)
      if (!active()) return

      if (step.action === 'approval') {
        const match = response?.status === 200 && JSON.stringify(response.body).match(/approval ID ([0-9a-f-]{36})/)
        if (!match) throw new Error('The approval request could not be confirmed.')
        setPhase('reviewing')
        await wait(reducedMotion ? 30 : 850)
        if (!active()) return
        response = await scenario('approve', match[1], sessionRef.current)
        if (!active()) return
      }

      if (!confirmed(step, response)) throw new Error('The live result could not be confirmed.')
      setCompleted(target + 1)
      setPhase('result')
    } catch (failure) {
      if (!active()) return
      setError(failure.message)
      setPhase('error')
    } finally {
      operationRef.current = false
      if (active()) setRunning(false)
    }
  }

  async function previous() {
    if (operationRef.current || busy || !prepared || phase === 'overview') return
    if (phase === 'complete') return showStep(scenes.length - 1)
    if (index > 0) return showStep(index - 1)
    operationRef.current = true
    setRunning(true)
    setPhase('overview')
    await wait(window.matchMedia('(prefers-reduced-motion: reduce)').matches ? 0 : 750)
    operationRef.current = false
    setRunning(false)
  }

  async function next() {
    if (operationRef.current || busy || !prepared || phase === 'complete') return
    if (phase === 'result' && index === scenes.length - 1) {
      operationRef.current = true
      setRunning(true)
      setPhase('complete')
      await wait(window.matchMedia('(prefers-reduced-motion: reduce)').matches ? 0 : 750)
      operationRef.current = false
      setRunning(false)
      return
    }
    const target = phase === 'overview' ? 0 : phase === 'error' ? index : index + 1
    await showStep(target)
  }

  const scene = scenes[index]
  const isComplete = phase === 'complete'
  const isError = phase === 'error'
  const isResult = phase === 'result'
  const focused = ['request', 'checking', 'reviewing', 'result'].includes(phase)
  const activity = phase === 'request' ? scene.request : phase === 'checking' ? scene.checking : phase === 'reviewing' ? scene.reviewing : scene.outcome
  const stateLabel = isResult ? 'Confirmed' : phase === 'reviewing' ? 'Demo reviewer' : phase === 'checking' ? 'Checking' : 'Request received'
  const nextIndex = ['idle', 'starting', 'overview'].includes(phase) ? 0 : phase === 'error' ? index : index + 1
  const nextLabel = running ? 'Working…' : isComplete ? 'Tour complete' : phase === 'result' && index === scenes.length - 1 ? 'View full flow →' : phase === 'error' ? 'Retry this step →' : nextIndex < completed ? 'Review next step →' : `Run step ${nextIndex + 1} →`

  return <section className="section page story-page">
    <div className="story-intro">
      <div className="story-intro-copy"><span className="eyebrow">INTERACTIVE PRODUCT TOUR</span><h1>See the decision behind every agent action.</h1><p className="intro">Move through six live examples at your own pace. Open each step to see the request, what AegisTrace checks, and the confirmed result.</p><div className="story-intro-meta"><span>6 actions</span><span>15-minute session</span><span>No account needed</span></div><div className="story-start"><button className="primary" disabled={running || busy} onClick={begin}>{running ? 'Preparing…' : prepared ? 'Restart tour ↗' : isError ? 'Try again ↗' : 'Start the demo ↗'}</button><span>Controlled sample data</span></div></div>
      <div className="story-flow" aria-label="Agent requests pass through AegisTrace before a tool can run"><div className="story-flow-unit"><small>01 / REQUEST</small><strong>Agent</strong><span>Asks to use a tool</span></div><b aria-hidden="true">→</b><div className="story-flow-unit story-flow-control"><small>02 / DECISION</small><strong>AegisTrace</strong><span>Checks and records</span></div><b aria-hidden="true">→</b><div className="story-flow-unit"><small>03 / RESULT</small><strong>Tool</strong><span>Runs only if allowed</span></div></div>
    </div>

    <div ref={playerRef} className={'story-player story-journey phase-' + phase + ' tone-' + scene.tone + (focused ? ' is-focused' : '')} aria-label="Animated AegisTrace product demonstration">
      <div className="story-player-top"><span><i className="story-live-dot" /> LIVE PRODUCT DEMO</span><span>{isComplete ? 'TOUR COMPLETE' : focused ? `STEP ${String(index + 1).padStart(2, '0')} / 06` : completed ? `${completed} OF 6 CONFIRMED` : 'READY TO BEGIN'}</span></div>
      <div className="story-progress" aria-hidden="true"><span style={{ width: `${completed / scenes.length * 100}%` }} /></div>
      <div className="journey-header"><span>{focused ? `ACTION ${String(index + 1).padStart(2, '0')} / 06` : 'THE COMPLETE FLOW'}</span><h2>{focused ? scene.title : isComplete ? 'All six actions confirmed.' : 'Six actions, one clear sequence.'}</h2><p>{focused ? scene.request : isComplete ? 'Use Previous to revisit a confirmed result without running it again.' : 'All steps are shown below. Use Next when you are ready to run the first one.'}</p></div>
      <div className="journey-stage">
        <div className="journey-viewport">
          <div className="journey-track" style={{ '--focus-offset': `${index * 164 + 75}px` }}>
            {scenes.map((step, position) => <div key={step.action} className={'journey-node' + (focused && position === index ? ' current' : '') + (position < completed ? ' done' : '')}>
              <span className="journey-node-number">{String(position + 1).padStart(2, '0')} / 06</span><span className="journey-node-icon" aria-hidden="true">{position < completed ? '✓' : sceneIcons[step.action]}</span><strong>{step.short}</strong><small>{position < completed ? 'Confirmed' : focused && position === index ? 'In progress' : 'Up next'}</small>
            </div>)}
          </div>
        </div>
        <div className={'journey-detail' + (focused ? ' open' : '')} aria-live="polite">
          {focused && <><div className="journey-detail-head"><span>STEP {String(index + 1).padStart(2, '0')} / 06</span><span className={'journey-state' + (isResult ? ' confirmed' : '')}>{stateLabel}</span></div><h3>{scene.title}</h3><div className="journey-detail-row"><small>WHAT THIS STEP DOES</small><p>{scene.about}</p></div><div className="journey-detail-row"><small>{isResult ? 'LIVE OUTCOME' : 'HAPPENING NOW'}</small><p>{activity}</p></div>{isResult && <p className="journey-detail-note">{scene.detail}</p>}</>}
        </div>
      </div>
      <div className="journey-map" aria-label="All six demo steps">{scenes.map((step, position) => <div key={step.action} className={'journey-map-step' + (position < completed ? ' done' : '') + (focused && position === index ? ' current' : '')}><i />{step.short}</div>)}</div>
      <div className="journey-controls"><button type="button" className="secondary" onClick={previous} disabled={!prepared || running || busy || phase === 'overview' || phase === 'idle' || phase === 'starting'}>← Previous</button><span>{prepared ? 'Move at your own pace. Previous does not rerun a step.' : 'Start the demo to prepare a live workspace.'}</span><button type="button" className="primary" onClick={next} disabled={!prepared || running || busy || isComplete}>{nextLabel}</button></div>
      {isError && <p className="journey-error" role="alert">The live demo paused before confirming this result. {error} Please try again in a moment.</p>}
    </div>

    <p className="story-footnote">This tour uses controlled tools and sample data. Each confirmed outcome comes from the live AegisTrace services, including policy checks, approval, data protection, activity records, and replay.</p>
  </section>
}
