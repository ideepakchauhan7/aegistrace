import { useEffect, useId, useRef, useState } from 'react'

const scenes = [
  { action: 'identity', title: 'The agent presents its credential', short: 'Identify agent', hint: 'Verify credentials', about: 'A temporary guest credential identifies the agent and its workspace.', request: 'The guest agent connects with its own token.', checking: 'AegisTrace authenticates the token and finds its workspace.', outcome: 'Identified. This agent can only act within its workspace.', detail: 'The same identity is checked on each later request.', tone: 'allow' },
  { action: 'list', title: 'Discover tools through one gateway', short: 'Discover tools', hint: 'Inspect capabilities', about: 'AegisTrace lists tools from two registered HTTP MCP endpoints.', request: 'The agent asks AegisTrace which tools are available.', checking: 'The gateway collects and names tools from both demo endpoints.', outcome: 'Listed. The agent sees one MCP connection with tools from both endpoints.', detail: 'The directory tool has a server prefix so its destination is unambiguous.', tone: 'allow' },
  { action: 'directory', title: 'Route a call and protect its result', short: 'Route + protect', hint: 'Secure request pathway', about: 'A named directory tool runs through the gateway, which protects its response.', request: 'The agent calls directory__lookup_contact.', checking: 'AegisTrace checks policy, routes the call, and inspects the result.', outcome: 'Allowed. The directory result reaches the agent with its email redacted.', detail: 'The synthetic contact came from the second MCP endpoint.', tone: 'protect' },
  { action: 'blocked', title: 'A disallowed call stops at the gateway', short: 'Block a call', hint: 'Filter unauthorized calls', about: 'Policy prevents a tool call from reaching its MCP endpoint.', request: 'The agent tries blocked_status.', checking: 'AegisTrace evaluates the tool name, role, and active policy.', outcome: 'Blocked. The downstream tool was never called.', detail: 'The denial is recorded before any downstream action.', tone: 'block' },
  { action: 'approval', title: 'A sensitive call needs a reviewer', short: 'Approve a call', hint: 'Grant permission', about: 'A separate demo reviewer approves one exact request.', request: 'The agent calls approval_status.', checking: 'AegisTrace holds the request for a human decision.', reviewing: 'A separate reviewer approves this request.', outcome: 'Approved. The reviewed call continues once.', detail: 'A later sensitive call would need its own approval.', tone: 'review' },
  { action: 'trace', title: 'Inspect the recorded call path', short: 'Inspect ledger', hint: 'Review system logs', about: 'A reviewer reads the calls and decisions saved during this session.', request: 'The reviewer opens the activity ledger.', checking: 'AegisTrace retrieves the recorded authorization and outcomes.', outcome: 'Recorded. The named directory call and decisions are visible.', detail: 'The record shows what was called and what policy decided.', tone: 'record' },
  { action: 'replay', title: 'Replay without calling tools again', short: 'Replay', hint: 'Repeat or inspect history', about: 'Stored outcomes are analyzed without another MCP tool call.', request: 'The reviewer replays the recorded activity.', checking: 'AegisTrace analyzes stored events offline.', outcome: 'Reviewed. No tool was run again.', detail: 'Previous also revisits a result without creating another call.', tone: 'record' },
]
const sceneIcons = { identity: '◇', list: '≡', directory: '↗', blocked: '×', approval: '◎', trace: '☷', replay: '↺' }
const gatewayFlowCenter = { x: 865, y: 350 }
const gatewayFlowPaths = Array.from({ length: 24 }, (_, index) => {
  const fromLeft = index % 2 === 0
  const lane = Math.floor(index / 2)
  const y = 18 + lane * 78
  const start = fromLeft ? 0 : 1200
  const firstControl = Math.round(start + (gatewayFlowCenter.x - start) * 0.45)
  const secondControl = Math.round(start + (gatewayFlowCenter.x - start) * 0.85)
  return {
    d: `M ${start} ${y} C ${firstControl} ${y}, ${secondControl} ${gatewayFlowCenter.y}, ${gatewayFlowCenter.x} ${gatewayFlowCenter.y}`,
    duration: `${6 + lane * 0.35}s`,
    delay: `${lane * 0.18}s`,
  }
})

function LiveDemoBackground() {
  const gradientId = useId().replaceAll(':', '')

  return <div className="live-demo-background" aria-hidden="true">
    <svg viewBox="0 0 1200 900" preserveAspectRatio="none">
      <defs>
        <radialGradient id={gradientId}>
          <stop stopColor="#ff7442" stopOpacity=".28" />
          <stop offset="1" stopColor="#ff7442" stopOpacity="0" />
        </radialGradient>
      </defs>
      <ellipse cx={gatewayFlowCenter.x} cy={gatewayFlowCenter.y} rx="270" ry="340" fill={`url(#${gradientId})`} />
      {gatewayFlowPaths.map((flow, index) => <g key={index}>
        <path className="live-demo-flow-path" d={flow.d} />
        <circle className="live-demo-flow-particle" r="3">
          <animateMotion dur={flow.duration} begin={flow.delay} repeatCount="indefinite" path={flow.d} />
        </circle>
      </g>)}
    </svg>
  </div>
}

function JourneyBeam({ containerRef, nodeRefs, layoutKey }) {
  const [geometry, setGeometry] = useState(null)

  useEffect(() => {
    const update = () => {
      const container = containerRef.current
      const nodes = nodeRefs.current.slice(0, scenes.length)
      if (!container || nodes.length !== scenes.length || nodes.some(node => !node)) return

      const bounds = container.getBoundingClientRect()
      if (!bounds.width || !bounds.height) return

      const points = nodes.map(node => {
        const rect = node.getBoundingClientRect()
        return {
          x: rect.left - bounds.left + rect.width / 2,
          y: rect.top - bounds.top + rect.height / 2,
        }
      })
      const path = points.map((point, index) => `${index ? 'L' : 'M'} ${point.x} ${point.y}`).join(' ')
      setGeometry(current => current?.path === path && current.width === bounds.width && current.height === bounds.height
        ? current
        : { path, width: bounds.width, height: bounds.height })
    }

    update()
    const observer = typeof ResizeObserver === 'undefined' ? null : new ResizeObserver(update)
    if (observer && containerRef.current) {
      observer.observe(containerRef.current)
      nodeRefs.current.slice(0, scenes.length).forEach(node => node && observer.observe(node))
    }
    window.addEventListener('resize', update)
    const settledLayout = window.setTimeout(update, 900)

    return () => {
      observer?.disconnect()
      window.removeEventListener('resize', update)
      window.clearTimeout(settledLayout)
    }
  }, [containerRef, nodeRefs, layoutKey])

  if (!geometry) return null

  return <svg className="journey-beam" aria-hidden="true" width={geometry.width} height={geometry.height} viewBox={`0 0 ${geometry.width} ${geometry.height}`}>
    <path className="journey-beam-base" d={geometry.path} />
    <path className="journey-beam-pulse" d={geometry.path} pathLength="1000" />
  </svg>
}

function confirmed(scene, response) {
  if (response?.status !== 200) return false
  const body = JSON.stringify(response.body ?? '')
  if (scene.action === 'identity') return Boolean(response.body?.workspaceId && response.body?.role === 'DEVELOPER')
  if (scene.action === 'list') {
    const names = response.body?.result?.tools?.map(tool => tool.name) ?? []
    return names.includes('read_status') && names.includes('directory__lookup_contact')
  }
  if (scene.action === 'directory') return body.includes('[REDACTED:EMAIL:') && !body.includes('demo@example.test')
  if (scene.action === 'blocked') return body.includes('Denied by policy')
  if (scene.action === 'approval') return body.includes('Approved demo status')
  if (scene.action === 'trace') return Array.isArray(response.body)
    && response.body.some(event => event.payload?.details?.tool === 'directory__lookup_contact')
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
  const journeyViewportRef = useRef(null)
  const journeyStepRefs = useRef([])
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
        await wait(reducedMotion ? 0 : 900)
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
    await wait(window.matchMedia('(prefers-reduced-motion: reduce)').matches ? 0 : 900)
    operationRef.current = false
    setRunning(false)
  }

  async function next() {
    if (operationRef.current || busy || !prepared || phase === 'complete') return
    if (phase === 'result' && index === scenes.length - 1) {
      operationRef.current = true
      setRunning(true)
      setPhase('complete')
      await wait(window.matchMedia('(prefers-reduced-motion: reduce)').matches ? 0 : 900)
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
    <LiveDemoBackground />
    <div className="story-intro">
      <div className="story-intro-copy"><span className="eyebrow">INTERACTIVE PRODUCT TOUR</span><h1>See the decision behind every agent action.</h1><p className="intro">Move through seven live steps at your own pace. Open each step to see the request, what AegisTrace checks, and the confirmed result.</p><div className="story-intro-meta"><span>7 steps</span><span>15-minute session</span><span>No account needed</span></div><div className="story-start"><button className="primary" disabled={running || busy} onClick={begin}>{running ? 'Preparing…' : prepared ? 'Restart tour ↗' : isError ? 'Try again ↗' : 'Start the demo ↗'}</button><span>Controlled sample data</span></div><div className="story-local-path" role="note"><strong>LOCAL CONNECTOR · ILLUSTRATIVE</strong><p>On your computer, the connector can start local npx MCP servers. It asks AegisTrace before each tool call and reports the outcome afterward. This browser tour uses hosted HTTP MCP endpoints.</p></div></div>
      <div className="story-flow" aria-label="Agent requests pass through AegisTrace before a tool can run"><div className="story-flow-unit"><small>01 / REQUEST</small><strong>Guest agent</strong><span>One MCP connection</span></div><b aria-hidden="true">→</b><div className="story-flow-unit story-flow-control"><small>02 / DECISION</small><strong>AegisTrace</strong><span>Authenticates, checks, records</span></div><b aria-hidden="true">→</b><div className="story-flow-unit"><small>03 / RESULT</small><strong>MCP services</strong><span>Named tools run if allowed</span></div></div>
    </div>

    <div ref={playerRef} className={'story-player story-journey phase-' + phase + ' tone-' + scene.tone + (focused ? ' is-focused' : '')} aria-label="Animated AegisTrace product demonstration">
      <div className="story-player-top"><span><i className="story-live-dot" /> LIVE PRODUCT DEMO</span><span>{isComplete ? 'TOUR COMPLETE' : focused ? `STEP ${String(index + 1).padStart(2, '0')} / 07` : completed ? `${completed} OF 7 CONFIRMED` : 'READY TO BEGIN'}</span></div>
      <div className="story-progress" aria-hidden="true"><span style={{ width: `${completed / scenes.length * 100}%` }} /></div>
      <div className="journey-header"><span>{focused ? `ACTION ${String(index + 1).padStart(2, '0')} / 07` : 'THE COMPLETE FLOW'}</span><h2>{focused ? scene.title : isComplete ? 'All seven steps confirmed.' : 'Seven steps, one guarded MCP connection.'}</h2><p>{focused ? scene.request : isComplete ? 'Use Previous to revisit a confirmed result without running it again.' : 'All steps are shown below. Use Next when you are ready to run the first one.'}</p></div>
      <div className="journey-stage">
        <div className="journey-viewport" ref={journeyViewportRef}>
          <JourneyBeam containerRef={journeyViewportRef} nodeRefs={journeyStepRefs} layoutKey={`${phase}-${index}-${completed}`} />
          <div className="journey-track" role="list" aria-label="Seven live demo steps" style={{ '--focus-offset': `${index * 164 + 75}px` }}>
            {scenes.map((step, position) => <div key={step.action} ref={element => { journeyStepRefs.current[position] = element }} role="listitem" className={'journey-node' + ((focused && position === index) || (!focused && position === 0 && completed === 0) ? ' current' : '') + (position < completed ? ' done' : '')}>
              <span className="journey-node-number">{String(position + 1).padStart(2, '0')}</span><span className="journey-node-status">{position < completed ? 'Done' : focused && position === index ? 'Running' : 'Up next'}</span><span className="journey-node-icon" aria-hidden="true">{position < completed ? '✓' : sceneIcons[step.action]}</span><strong>{step.short}</strong><small>{step.hint}</small>
            </div>)}
          </div>
        </div>
        <div className={'journey-detail' + (focused ? ' open' : '')} aria-live="polite">
          {focused && <><div className="journey-detail-head"><span>STEP {String(index + 1).padStart(2, '0')} / 07</span><span className={'journey-state' + (isResult ? ' confirmed' : '')}>{stateLabel}</span></div><h3>{scene.title}</h3><div className="journey-detail-row"><small>WHAT THIS STEP DOES</small><p>{scene.about}</p></div><div className="journey-detail-row"><small>{isResult ? 'LIVE OUTCOME' : 'HAPPENING NOW'}</small><p>{activity}</p></div>{isResult && <p className="journey-detail-note">{scene.detail}</p>}</>}
        </div>
      </div>
      <div className="journey-map" aria-label="All seven demo steps">{scenes.map((step, position) => <div key={step.action} className={'journey-map-step' + (position < completed ? ' done' : '') + (focused && position === index ? ' current' : '')}><i />{step.short}</div>)}</div>
      <div className="journey-controls"><button type="button" className="secondary" onClick={previous} disabled={!prepared || running || busy || phase === 'overview' || phase === 'idle' || phase === 'starting'}>← Previous</button><span>{prepared ? 'Move at your own pace. Previous does not rerun a step.' : 'Start the demo to prepare a live workspace.'}</span><button type="button" className="primary" onClick={next} disabled={!prepared || running || busy || isComplete}>{nextLabel}</button></div>
      {isError && <p className="journey-error" role="alert">The live demo paused before confirming this result. {error} Please try again in a moment.</p>}
    </div>

    <p className="story-footnote">The seven steps use live hosted MCP endpoints and controlled sample data. The local npx connector path above is illustrative; this browser does not run tools on your computer.</p>
  </section>
}
