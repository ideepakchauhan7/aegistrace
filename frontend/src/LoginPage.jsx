import { useState } from 'react'
import './LoginPage.css'

export default function LoginPage({ enabled, onManual, onDemo, onAuthenticated }) {
  const [mode, setMode] = useState('login')
  const [email, setEmail] = useState('')
  const [name, setName] = useState('')
  const [password, setPassword] = useState('')
  const [code, setCode] = useState('')
  const [message, setMessage] = useState('')
  const [busy, setBusy] = useState(false)
  async function submit(path, body) {
    setBusy(true); setMessage('')
    try {
      const response = await fetch('/api/v1/auth/' + path, { method: 'POST', credentials: 'same-origin',
        headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(body) })
      const result = await response.json().catch(() => ({}))
      if (!response.ok) throw new Error(result.detail || result.error || 'Request failed. Try again.')
      return result
    } catch (error) { setMessage(error.message); return null }
    finally { setBusy(false) }
  }
  async function sendCode() {
    const result = await submit('verification-code', { email })
    if (result) setMessage('Check your email for a six-digit code. It expires in 10 minutes.')
  }
  async function authenticate() {
    const result = await submit(mode === 'login' ? 'login' : 'register',
      mode === 'login' ? { email, password } : { email, name, password, code })
    if (result?.authenticated) onAuthenticated()
  }
  return <section className="section page login-page">
    <div className="login-copy">
      <span className="eyebrow">HOSTED AEGISTRACE</span>
      <h1>Your agents, your workspace.</h1>
      <p>Use your email and password. New accounts verify their email with a one-time code before AegisTrace creates a private workspace.</p>
      {!enabled && <p className="login-unavailable">The account service is not responding yet. You can see the login and signup form below; submissions will work when the hosted gateway is ready.</p>}
      <div className="login-form">
        <div className="login-tabs"><button type="button" className={mode === 'login' ? 'active' : ''} onClick={() => { setMode('login'); setMessage('') }}>Log in</button><button type="button" className={mode === 'signup' ? 'active' : ''} onClick={() => { setMode('signup'); setMessage('') }}>Sign up</button></div>
        {mode === 'signup' && <label>Name<input autoComplete="name" value={name} onChange={e => setName(e.target.value)} /></label>}
        <label>Email<input type="email" autoComplete="email" value={email} onChange={e => setEmail(e.target.value)} /></label>
        <label>Password<input type="password" autoComplete={mode === 'login' ? 'current-password' : 'new-password'} value={password} onChange={e => setPassword(e.target.value)} />{mode === 'signup' && <small>At least 12 characters.</small>}</label>
        {mode === 'signup' && <><button type="button" className="secondary" disabled={busy || !email} onClick={sendCode}>Send verification code</button><label>Email verification code<input inputMode="numeric" maxLength={6} autoComplete="one-time-code" value={code} onChange={e => setCode(e.target.value.replace(/\D/g, '').slice(0, 6))} /></label></>}
        {message && <p className="login-error" role="status">{message}</p>}
        <button type="button" className="primary" disabled={busy || !email || !password || (mode === 'signup' && (!name || code.length !== 6))} onClick={authenticate}>{busy ? 'Please wait…' : mode === 'login' ? 'Log in' : 'Verify email and create account'}</button>
      </div>
      <div className="login-alternatives"><button className="text-button" type="button" onClick={onManual}>Have a workspace credential? Use the existing Console →</button><button className="text-button" type="button" onClick={onDemo}>Explore the public live demo →</button></div>
    </div>
    <div className="login-flow" aria-label="What happens after sign-up"><div><span>01</span><strong>Verify email</strong><p>Enter the short code we send you.</p></div><div><span>02</span><strong>Get a private workspace</strong><p>AegisTrace creates it after verification.</p></div><div><span>03</span><strong>Connect an agent</strong><p>Generate an agent credential in Console.</p></div></div>
  </section>
}
