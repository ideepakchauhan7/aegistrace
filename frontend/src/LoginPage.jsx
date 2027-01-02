import { Component, lazy, Suspense, useEffect, useState } from 'react'
import './LoginPage.css'

const LoginLetterGlitch = lazy(() => import('./components/LoginLetterGlitch'))

class VisualBoundary extends Component {
  state = { failed: false }
  static getDerivedStateFromError() { return { failed: true } }
  render() { return this.state.failed ? <VisualFallback /> : this.props.children }
}

function VisualFallback() {
  return <div className="auth-letter auth-letter-loading" aria-hidden="true" />
}

export default function LoginPage({ enabled, onAuthenticated }) {
  const [mode, setMode] = useState('login')
  const [email, setEmail] = useState('')
  const [name, setName] = useState('')
  const [password, setPassword] = useState('')
  const [code, setCode] = useState('')
  const [message, setMessage] = useState('')
  const [busy, setBusy] = useState(false)
  const [showLetters, setShowLetters] = useState(false)
  useEffect(() => {
    const timer = window.setTimeout(() => setShowLetters(true), 500)
    return () => window.clearTimeout(timer)
  }, [])
  async function submit(path, body) {
    setBusy(true); setMessage('')
    const controller = new AbortController()
    const timeout = window.setTimeout(() => controller.abort(), 10000)
    try {
      const response = await fetch('/api/v1/auth/' + path, { method: 'POST', credentials: 'same-origin',
        headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(body), signal: controller.signal })
      const result = await response.json().catch(() => null)
      if (!response.ok) throw new Error(result?.error || result?.detail || result?.message || ({
        400: 'Check the information you entered and try again.',
        401: 'Email or password is incorrect.',
        404: 'The account service endpoint is unavailable right now.',
      })[response.status] || (response.status >= 500
        ? 'The account service is unavailable right now. Please try again shortly.'
        : 'Sign in could not be completed. Please try again.'))
      if (!result || typeof result !== 'object') throw new Error('The account service returned an invalid response. Please try again shortly.')
      return result
    } catch (error) {
      setMessage(error.name === 'AbortError' ? 'The account service took too long to respond. Please try again.'
        : error instanceof TypeError ? 'Could not reach the account service. Please try again shortly.' : error.message)
      return null
    } finally { window.clearTimeout(timeout); setBusy(false) }
  }
  async function sendCode() {
    const result = await submit(mode === 'reset' ? 'password-reset-code' : 'verification-code', { email })
    if (result) setMessage(mode === 'reset'
      ? 'If this email has a password account, check it for a six-digit code. It expires in 10 minutes.'
      : 'Check your email for a six-digit code. It expires in 10 minutes.')
  }
  async function authenticate() {
    const path = mode === 'login' ? 'login' : mode === 'reset' ? 'reset-password' : 'register'
    const result = await submit(path,
      mode === 'login' ? { email, password } : mode === 'reset' ? { email, password, code } : { email, name, password, code })
    if (mode === 'reset' && result) {
      setMode('login')
      setPassword('')
      setCode('')
      setMessage('Password updated. Sign in with your new password.')
      return
    }
    if (result?.authenticated) onAuthenticated()
    else if (result) setMessage('Sign in did not complete. Please try again shortly.')
  }
  return <section className="login-page" aria-label="AegisTrace account access">
    <div className="auth-shell">
      <div className="auth-panel">
        <div className="auth-panel-inner">
          <div className="auth-nav"><div className="login-brand"><span className="login-brand-mark">A</span><strong>AegisTrace</strong></div><a href="#home">← Back to site</a></div>
          <span className="eyebrow">PRIVATE WORKSPACE</span>
          <h1>{mode === 'login' ? 'Welcome back.' : mode === 'reset' ? 'Reset your password.' : 'Create your account.'}</h1>
          <p className="auth-panel-intro">{mode === 'login' ? 'Sign in to manage your agents and tools.' : mode === 'reset' ? 'We will email you a code to set a new password.' : 'Verify your email to create a private workspace.'}</p>
          {!enabled && <p className="login-unavailable" role="status">Account service is unavailable. You can still explore the demo; sign in will work when the service is back.</p>}
          <form className={`login-form ${mode === 'signup' ? 'login-form-signup' : 'login-form-login'}`} onSubmit={event => { event.preventDefault(); if (!busy) authenticate() }}>
            <div className="login-tabs"><button type="button" className={mode === 'login' ? 'active' : ''} onClick={() => { setMode('login'); setMessage('') }}>Log in</button><button type="button" className={mode === 'signup' ? 'active' : ''} onClick={() => { setMode('signup'); setMessage('') }}>Sign up</button></div>
            {mode === 'signup' && <label>Name<input autoComplete="name" value={name} onChange={e => setName(e.target.value)} /></label>}
            <label>Email<input type="email" autoComplete="email" value={email} onChange={e => setEmail(e.target.value)} /></label>
            <label>{mode === 'reset' ? 'New password' : 'Password'}<input type="password" autoComplete={mode === 'login' ? 'current-password' : 'new-password'} value={password} onChange={e => setPassword(e.target.value)} />{mode !== 'login' && <small>At least 12 characters.</small>}</label>
            {mode !== 'login' && <><button type="button" className="secondary" disabled={busy || !email} onClick={sendCode}>Send verification code</button><label>Email verification code<input inputMode="numeric" maxLength={6} autoComplete="one-time-code" value={code} onChange={e => setCode(e.target.value.replace(/\D/g, '').slice(0, 6))} /></label></>}
            {mode === 'login' && <button type="button" className="text-button" onClick={() => { setMode('reset'); setPassword(''); setCode(''); setMessage('') }}>Forgot password?</button>}
            {mode === 'reset' && <button type="button" className="text-button" onClick={() => { setMode('login'); setPassword(''); setCode(''); setMessage('') }}>Back to log in</button>}
            {message && <p className="login-error" role="status">{message}</p>}
            <button type="submit" className="primary auth-submit" disabled={busy || !email || !password || (mode !== 'login' && (code.length !== 6 || (mode === 'signup' && !name)))}>{busy ? 'Please wait…' : mode === 'login' ? 'Log in' : mode === 'reset' ? 'Reset password' : 'Verify email and create account'}</button>
          </form>
          <p className="auth-explore">Just looking around? <a href="#playground">Explore the live demo <span aria-hidden="true">↗</span></a></p>
        </div>
      </div>
      <aside className="auth-visual">
        <div className="auth-visual-copy"><span className="auth-visual-kicker">AGENT SECURITY PLATFORM</span><h2>Keep every tool call in view.</h2><p>One private workspace to connect your agents, define what they can do, and review every decision.</p></div>
        <div className="auth-letter-stage">
          <VisualBoundary><Suspense fallback={<VisualFallback />}>
            {showLetters ? <LoginLetterGlitch /> : <VisualFallback />}
          </Suspense></VisualBoundary>
        </div>
        <div className="auth-visual-foot"><span>IDENTITY</span><i>·</i><span>POLICY</span><i>·</i><span>EVIDENCE</span></div>
      </aside>
    </div>
  </section>
}
