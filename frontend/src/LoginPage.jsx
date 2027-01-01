import './LoginPage.css'

export default function LoginPage({ enabled, failed, onManual, onDemo }) {
  return <section className="section page login-page">
    <div className="login-copy">
      <span className="eyebrow">HOSTED AEGISTRACE</span>
      <h1>Your agents, your workspace.</h1>
      <p>Sign in to create your private workspace. From the Console you can issue an agent credential, connect MCP tools, and control which calls are allowed.</p>
      {failed && <p className="login-error" role="alert">Google sign-in did not finish. Please try again.</p>}
      {enabled ? <a className="primary login-google" href="/oauth2/authorization/google">
        <span className="google-mark" aria-hidden="true">G</span> Continue with Google
      </a> : <p className="login-unavailable">Hosted sign-in is not configured on this deployment yet.</p>}
      <div className="login-alternatives">
        <button className="text-button" type="button" onClick={onManual}>Have a workspace credential? Use the existing Console →</button>
        <button className="text-button" type="button" onClick={onDemo}>Explore the public live demo →</button>
      </div>
    </div>
    <div className="login-flow" aria-label="What happens after sign-in">
      <div><span>01</span><strong>Sign in</strong><p>Use your Google account.</p></div>
      <div><span>02</span><strong>Get a private workspace</strong><p>AegisTrace creates it on your first sign-in.</p></div>
      <div><span>03</span><strong>Connect an agent</strong><p>Issue a credential and add one MCP connection.</p></div>
    </div>
  </section>
}
