// From Uiverse.io by Manish-Tamang - https://uiverse.io/Manish-Tamang/empty-firefox-58
// MIT License, Copyright (c) Manish-Tamang (Manish Tamang)
import './Terminal.css'

export default function Terminal({ command }) {
  return (
    <aside className="terminal-card" aria-label="Bash command">
      <div className="terminal-header">
        <div className="terminal-lights" aria-hidden="true">
          <span className="terminal-light terminal-light-red" />
          <span className="terminal-light terminal-light-yellow" />
          <span className="terminal-light terminal-light-green" />
        </div>
        <p>bash</p>
      </div>
      <pre className="terminal-content"><code><span className="terminal-command"><span className="terminal-prompt">$ </span>{command}</span>{'\n'}<span className="terminal-prompt">$</span></code></pre>
    </aside>
  )
}
