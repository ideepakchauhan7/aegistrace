import { useEffect, useRef, useState } from 'react'

const scenes = [
  { action: 'read', title: 'A safe request goes through', short: 'Safe request', request: 'The agent asks for a service update.', checking: 'AegisTrace checks who is asking and what they can do.', outcome: 'Allowed. The agent gets the service update.', detail: 'Useful work keeps moving when it meets the rules.', destination: 'Demo service', tone: 'allow' },
  { action: 'blocked', title: 'An unsafe action stops', short: 'Blocked action', request: 'The agent tries a tool it is not allowed to use.', checking: 'AegisTrace checks the request against its policy.', outcome: 'Blocked. The tool was never called.', detail: 'The rule is enforced before an unwanted action can reach the tool.', destination: 'Tool not reached', tone: 'block' },
  { action: 'secret', title: 'Private data stays private', short: 'Protected data', request: 'The agent asks for a contact from the demo service.', checking: 'AegisTrace checks the service response for private data.', outcome: 'Protected. The email address was removed.', detail: 'The agent receives the useful response without the private email.', destination: 'Demo service', tone: 'protect' },
  { action: 'approval', title: 'A sensitive action waits', short: 'Approval', request: 'The agent requests an action that needs approval.', checking: 'AegisTrace pauses this exact request for review.', reviewing: 'A separate demo reviewer checks this one request.', outcome: 'Approved. Only the reviewed request continues.', detail: 'Approval does not give the agent permanent permission.', destination: 'Demo reviewer', tone: 'review' },
  { action: 'trace', title: 'Every decision leaves a record', short: 'Activity record', request: 'A reviewer looks back at the demo activity.', checking: 'AegisTrace retrieves the recorded events.', outcome: 'Recorded. The request history is ready to inspect.', detail: 'Reviewers can see what happened without relying on the agent’s account.', destination: 'Activity record', tone: 'record', reviewer: true },
  { action: 'replay', title: 'Review without repeating actions', short: 'Safe review', request: 'The reviewer revisits the recorded run.', checking: 'AegisTrace analyzes stored outcomes.', outcome: 'Reviewed. The tool was not run again.', detail: 'Past decisions can be examined without repeating their effects.', destination: 'Past activity', tone: 'record', reviewer: true },
]
const cardTypes = { read: 'POLICY', blocked: 'BOUNDARY', secret: 'DATA PROTECTION', approval: 'REVIEW', trace: 'EVIDENCE', replay: 'REPLAY' }
const cardIcons = { read: '↗', blocked: '×', secret: '✳', approval: '✓', trace: '≡', replay: '↺' }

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
  const [error, setError] = useState('')
  const runRef = useRef(0)
  useEffect(() => () => { runRef.current += 1 }, [])

  async function begin() {
    if (running || busy) return
    const run = ++runRef.current
    const active = () => runRef.current === run
    const reducedMotion = window.matchMedia('(prefers-reduced-motion: reduce)').matches
    setRunning(true)
    setError('')
    setCompleted(0)
    setIndex(0)
    setPhase('starting')

    try {
      const ready = await startGuest()
      if (!active()) return
      if (!ready?.ok) throw new Error(ready?.error?.includes('capacity') ? 'The public demo is busy right now.' : 'The demo is unavailable right now.')

      for (let position = 0; position < scenes.length; position += 1) {
        const scene = scenes[position]
        setIndex(position)
        setPhase('request')
        await wait(reducedMotion ? 50 : 900)
        if (!active()) return
        setPhase('checking')
        let response = await scenario(scene.action, undefined, ready.session)
        if (!active()) return

        if (scene.action === 'approval') {
          const match = response?.status === 200 && JSON.stringify(response.body).match(/approval ID ([0-9a-f-]{36})/)
          if (!match) throw new Error('The approval request could not be confirmed.')
          setPhase('reviewing')
          await wait(reducedMotion ? 50 : 1300)
          if (!active()) return
          response = await scenario('approve', match[1], ready.session)
          if (!active()) return
        }

        if (!confirmed(scene, response)) throw new Error('The live result could not be confirmed.')
        await wait(reducedMotion ? 0 : 550)
        if (!active()) return
        setPhase('result')
        setCompleted(position + 1)
        await wait(reducedMotion ? 150 : 2300)
        if (!active()) return
      }
      setPhase('complete')
    } catch (failure) {
      if (!active()) return
      setError(failure.message)
      setPhase('error')
    } finally {
      if (active()) setRunning(false)
    }
  }

  const scene = scenes[index]
  const isComplete = phase === 'complete'
  const isError = phase === 'error'
  const isResult = phase === 'result' || isComplete
  const message = phase === 'starting' ? 'Preparing your private demo…'
    : phase === 'request' ? scene.request
      : phase === 'checking' ? scene.checking
        : phase === 'reviewing' ? scene.reviewing
          : isError ? 'The live demo paused before confirming this result.'
            : isResult ? scene.outcome : 'One click shows how AegisTrace handles real agent actions.'

  return <section className="section page story-page">
    <div className="story-intro">
      <div className="story-intro-copy"><span className="eyebrow">INTERACTIVE PRODUCT TOUR</span><h1>See the decision behind every agent action.</h1><p className="intro">Watch an agent ask to use a tool. AegisTrace checks the request, decides what can proceed, and records what happened. Six short examples run in an isolated demo workspace.</p><div className="story-intro-meta"><span>6 actions</span><span>15-minute session</span><span>No account needed</span></div><div className="story-start"><button className="primary" disabled={running || busy} onClick={begin}>{running ? 'Demo in progress…' : isComplete ? 'Watch again ↗' : isError ? 'Try again ↗' : 'Start the demo ↗'}</button><span>Controlled sample data</span></div></div>
      <div className="story-flow" aria-label="Agent requests pass through AegisTrace before a tool can run"><div className="story-flow-unit"><small>01 / REQUEST</small><strong>Agent</strong><span>Asks to use a tool</span></div><b aria-hidden="true">→</b><div className="story-flow-unit story-flow-control"><small>02 / DECISION</small><strong>AegisTrace</strong><span>Checks and records</span></div><b aria-hidden="true">→</b><div className="story-flow-unit"><small>03 / RESULT</small><strong>Tool</strong><span>Runs only if allowed</span></div></div>
    </div>

    <div className={'story-player phase-' + phase + ' tone-' + scene.tone} aria-label="Animated AegisTrace product demonstration">
      <div className="story-player-top"><span><i className="story-live-dot" /> LIVE PRODUCT DEMO</span><span>{phase === 'idle' ? 'READY TO BEGIN' : isComplete ? 'TOUR COMPLETE' : `SCENE ${String(index + 1).padStart(2, '0')} / 06`}</span></div>
      <div className="story-progress" aria-hidden="true"><span style={{ width: `${completed / scenes.length * 100}%` }} /></div>
      <div className="story-card-stack">
        {scenes.map((item, position) => {
          const verified = position < completed
          const active = position === index && phase !== 'idle'
          const status = verified ? 'Confirmed' : active ? isError ? 'Paused' : phase === 'reviewing' ? 'In review' : phase === 'checking' ? 'Checking' : phase === 'request' ? 'Requested' : 'Preparing' : 'Up next'
          return <article key={item.action} className={'story-feature-card card-' + item.action + (active ? ' is-active' : '') + (verified ? ' is-verified' : '')} style={{ '--stack-index': position, '--stack-offset': `${position * 69}px`, '--stack-offset-tablet': `${position * 64}px`, '--stack-offset-mobile': `${position * 58}px`, '--stack-delay': `${position * 120}ms` }}>
            <div className="story-card-content"><div className="story-card-kicker"><span>{String(position + 1).padStart(2, '0')} / 06</span><span>{cardTypes[item.action]}</span></div><h3>{item.title}</h3><p>{verified ? item.outcome : active ? message : item.request}</p><span className="story-card-status"><i />{status}</span></div>
            <div className="story-card-art" aria-hidden="true"><div className="story-art-orbit"><i /><i /></div><span className="story-art-symbol">{cardIcons[item.action]}</span></div>
          </article>
        })}
      </div>
      <div className="story-caption" aria-live="polite"><span className="story-caption-label">{isError ? 'DEMO PAUSED' : isComplete ? 'TOUR COMPLETE' : phase === 'reviewing' ? 'REVIEW IN PROGRESS' : isResult ? 'CONFIRMED RESULT' : phase === 'idle' ? 'WHAT YOU WILL SEE' : 'HAPPENING NOW'}</span><h2>{phase === 'idle' ? 'One click. Six real decisions.' : isComplete ? 'Every action stayed in view.' : scene.title}</h2><p>{message}</p>{isResult && <small>{scene.detail}</small>}{isError && <small>{error} Please try again in a moment.</small>}</div>
    </div>

    <div className="story-timeline" aria-label={`${completed} of 6 scenes completed`}>{scenes.map((item, position) => <div key={item.action} className={'story-milestone ' + (position < completed ? 'done' : position === index && running ? 'current' : '')}><span className="story-milestone-mark">{position < completed ? '✓' : String(position + 1).padStart(2, '0')}</span><span>{item.short}</span></div>)}</div>
    <p className="story-footnote">This tour uses controlled tools and sample data. Each confirmed outcome comes from the live AegisTrace services, including policy checks, approval, data protection, activity records, and replay.</p>
  </section>
}
