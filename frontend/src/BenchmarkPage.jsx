import { useState } from 'react'

const filters = [
  { id: 'all', label: 'All results', count: 6 },
  { id: 'hosted', label: 'Hosted', count: 1 },
  { id: 'local', label: 'Local', count: 4 },
  { id: 'adoption', label: 'Adoption', count: 1 },
]

function ResultHeader({ category, status }) {
  return <div className="benchmark-result-header">
    <span>{category}</span>
    {status && <span className="benchmark-result-status">{status}</span>}
  </div>
}

function ResultRow({ label, value, bar }) {
  return <div className={`benchmark-result-row${bar ? ' benchmark-result-row-chart' : ''}`}>
    <span>{label}</span>
    {bar && <span className="benchmark-inline-bar" aria-hidden="true"><i style={{ width: `${bar}%` }} /></span>}
    <strong>{value}</strong>
  </div>
}

export default function BenchmarkPage() {
  const [filter, setFilter] = useState('all')
  const showHosted = filter === 'all' || filter === 'hosted'
  const showLocal = filter === 'all' || filter === 'local'
  const showAdoption = filter === 'all' || filter === 'adoption'

  return <section className="section page benchmarks-page">
    <header className="benchmark-dashboard-header">
      <div>
        <span className="benchmark-breadcrumb">OBSERVABILITY <span>/</span> BENCHMARKS</span>
        <h1>Benchmark dashboard</h1>
        <p>Performance, reliability, and security signals</p>
      </div>
      <div className="benchmark-snapshot"><span className="benchmark-live-dot" /> Snapshot <time dateTime="2027-01-02">Jan 2, 2027</time></div>
    </header>

    <div className="benchmark-overview" aria-label="Benchmark overview">
      <div className="benchmark-overview-card">
        <span>HOSTED SUCCESS RATE</span>
        <strong>100<small>%</small></strong>
        <p>100 calls · concurrency 4</p>
      </div>
      <div className="benchmark-overview-card">
        <span>HOSTED LATENCY · P50</span>
        <strong>7.13<small> s</small></strong>
        <p>workers.dev → Azure</p>
      </div>
      <div className="benchmark-overview-card">
        <span>LOCAL OVERHEAD · P50</span>
        <strong>+19<small> ms</small></strong>
        <p>Gateway vs direct</p>
      </div>
      <div className="benchmark-overview-card benchmark-overview-warning">
        <span>PRODUCTION BASELINE</span>
        <strong>Not measured</strong>
        <p>Demo and controlled runs only</p>
      </div>
    </div>

    <div className="benchmark-baseline-note">
      <span className="benchmark-note-icon">!</span>
      <p><strong>Production benchmark not run.</strong> No sustained production-like load test or production telemetry validation has been completed.</p>
    </div>

    <div className="benchmark-results-toolbar">
      <div>
        <h2>Benchmark runs</h2>
        <span>6 measurement groups · latest snapshot Jan 2, 2027</span>
      </div>
      <div className="benchmark-filters" role="group" aria-label="Filter benchmark results">
        {filters.map(({ id, label, count }) => <button
          key={id}
          type="button"
          aria-pressed={filter === id}
          onClick={() => setFilter(id)}
        >{label}<span>{count}</span></button>)}
      </div>
    </div>

    <div className="benchmark-results-grid">
      {showHosted && <article className="benchmark-result benchmark-result-hosted benchmark-result-wide" aria-labelledby="benchmark-hosted-title">
        <ResultHeader category="HOSTED · END-TO-END" status="100 / 100 passed" />
        <div className="benchmark-hosted-layout">
          <div className="benchmark-hosted-lead">
            <h3 id="benchmark-hosted-title">MCP request latency</h3>
            <p>Frontend proxy → Azure gateway · concurrency 4</p>
            <strong>7.13 <small>s</small></strong>
            <span>Median round-trip · p50</span>
          </div>
          <div className="benchmark-percentile-chart" role="img" aria-label="Latency percentiles: p50 7.13 seconds, p95 7.74 seconds, p99 8.70 seconds">
            <div className="benchmark-bar-row"><span>p50</span><div><i style={{ width: '82%' }} /></div><strong>7.13 s</strong></div>
            <div className="benchmark-bar-row"><span>p95</span><div><i style={{ width: '89%' }} /></div><strong>7.74 s</strong></div>
            <div className="benchmark-bar-row"><span>p99</span><div><i style={{ width: '100%' }} /></div><strong>8.70 s</strong></div>
          </div>
        </div>
        <div className="benchmark-result-footer">
          <span>First request <strong>5.95 s</strong></span>
          <span>Throughput <strong>0.55 calls/s</strong></span>
          <span>Cold start <strong>Unverified</strong></span>
        </div>
      </article>}

      {showLocal && <>
        <article className="benchmark-result benchmark-result-performance" aria-labelledby="benchmark-overhead-title">
          <ResultHeader category="LOCAL · PERFORMANCE" />
          <h3 id="benchmark-overhead-title">Gateway overhead</h3>
          <p className="benchmark-result-context">Controlled demo server · 1,000 requests per mode · concurrency 10</p>
          <div className="benchmark-result-rows">
            <ResultRow label="Added p50" value="+19.0 ms" bar={69} />
            <ResultRow label="Added p95" value="+25.1 ms" bar={91} />
            <ResultRow label="Added p99" value="+27.7 ms" bar={100} />
          </div>
        </article>

        <article className="benchmark-result" aria-labelledby="benchmark-reliability-title">
          <ResultHeader category="LOCAL · RESILIENCE" />
          <h3 id="benchmark-reliability-title">Fault recovery</h3>
          <div className="benchmark-fault-case">
            <span>GATEWAY STOP</span>
            <strong>13.8 s <small>recovery</small></strong>
            <p>8 of 59 probes failed · 0 missing outcomes observed</p>
          </div>
          <div className="benchmark-fault-case">
            <span>DATABASE STOP</span>
            <strong>10.28 s <small>p99</small></strong>
            <p>0 of 53 probes failed · 0 missing outcomes observed</p>
          </div>
          <p className="benchmark-result-footnote">Local Compose tests · audit comparison is count-based.</p>
        </article>

        <article className="benchmark-result" aria-labelledby="benchmark-security-title">
          <ResultHeader category="LOCAL · SECURITY" status="PROBES PASSED" />
          <h3 id="benchmark-security-title">Isolation & protection</h3>
          <div className="benchmark-result-rows">
            <ResultRow label="Cross-tenant attempts blocked" value="10 / 10" />
            <ResultRow label="Policy bypasses rejected" value="10 / 10" />
            <ResultRow label="Sensitive values redacted" value="10 / 10" />
            <ResultRow label="Safe-field false positives" value="0" />
          </div>
        </article>

        <article className="benchmark-result" aria-labelledby="benchmark-integration-title">
          <ResultHeader category="LOCAL · CONNECTORS" />
          <h3 id="benchmark-integration-title">MCP integrations</h3>
          <div className="benchmark-result-rows">
            <ResultRow label="Connector tests" value="4 / 4" />
            <ResultRow label="Calls with ledger outcomes" value="3 / 3" />
            <ResultRow label="Guest smoke scenarios" value="7 / 7" />
          </div>
          <p className="benchmark-result-footnote">Live Codex and Claude Code sessions not measured.</p>
        </article>
      </>}

      {showAdoption && <article className="benchmark-result benchmark-result-adoption" aria-labelledby="benchmark-adoption-title">
        <ResultHeader category="PACKAGE · ADOPTION" />
        <h3 id="benchmark-adoption-title">npm downloads</h3>
        <strong className="benchmark-adoption-value">544</strong>
        <p>Dec 3, 2026 – Jan 1, 2027</p>
        <svg className="benchmark-adoption-chart" viewBox="0 0 260 42" preserveAspectRatio="none" role="img" aria-label="Daily downloads: zero from December 3 to December 31, then 544 on January 1">
          <path className="benchmark-adoption-area" d="M0 39 L251 39 C255 39 257 24 260 4 L260 39 Z" />
          <path className="benchmark-adoption-line" d="M0 39 L251 39 C255 39 257 24 260 4" />
        </svg>
        <p className="benchmark-result-footnote">Downloads are not unique users. Active workspaces and platform-wide calls are unavailable.</p>
      </article>}
    </div>

    <p className="benchmark-dashboard-footnote">Controlled snapshots, not production SLOs. A production test requires an approved staging environment, representative workload, agreed limits, and gateway/database telemetry.</p>
  </section>
}
