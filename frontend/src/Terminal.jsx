// From Uiverse.io by Manish-Tamang - https://uiverse.io/Manish-Tamang/empty-firefox-58
// MIT License, Copyright (c) Manish-Tamang (Manish Tamang)
import { useEffect, useRef, useState } from 'react'
import './Terminal.css'

export default function Terminal({ command }) {
  const terminalRef = useRef(null)
  const [visible, setVisible] = useState(false)
  const [typedCommand, setTypedCommand] = useState('')

  useEffect(() => {
    const terminal = terminalRef.current
    if (!terminal || typeof IntersectionObserver === 'undefined') {
      setVisible(true)
      return
    }

    const observer = new IntersectionObserver(([entry]) => {
      if (entry.isIntersecting) {
        setVisible(true)
        observer.disconnect()
      }
    }, { threshold: 0.3 })

    observer.observe(terminal)
    return () => observer.disconnect()
  }, [])

  useEffect(() => {
    setTypedCommand('')
    if (!visible) return

    if (window.matchMedia?.('(prefers-reduced-motion: reduce)').matches) {
      setTypedCommand(command)
      return
    }

    let position = 0
    const timer = window.setInterval(() => {
      position += 1
      setTypedCommand(command.slice(0, position))
      if (position >= command.length) window.clearInterval(timer)
    }, 18)

    return () => window.clearInterval(timer)
  }, [command, visible])

  return (
    <aside ref={terminalRef} className="terminal-card" aria-label="Terminal command preview">
      <div className="terminal-header">
        <div className="terminal-lights" aria-hidden="true">
          <span className="terminal-light terminal-light-red" />
          <span className="terminal-light terminal-light-yellow" />
          <span className="terminal-light terminal-light-green" />
        </div>
        <p>bash — command preview</p>
      </div>
      <pre className="terminal-content"><code aria-label={`Command: ${command}`} aria-live="off"><span className="terminal-prompt">$ </span><span className="terminal-command">{typedCommand}</span><span className="terminal-cursor" aria-hidden="true" /></code></pre>
    </aside>
  )
}
