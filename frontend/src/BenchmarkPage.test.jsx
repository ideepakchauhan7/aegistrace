// @vitest-environment jsdom
import { afterEach, expect, test } from 'vitest'
import { cleanup, fireEvent, render, screen } from '@testing-library/react'
import BenchmarkPage from './BenchmarkPage.jsx'

afterEach(cleanup)

test('presents benchmark results in a dashboard with scope and caveats', () => {
  render(<BenchmarkPage />)

  expect(screen.getByRole('heading', { name: 'Benchmark dashboard' })).toBeTruthy()
  expect(screen.getByRole('heading', { name: 'MCP request latency' })).toBeTruthy()
  expect(screen.getByText('7.13 s', { selector: 'strong' })).toBeTruthy()
  expect(screen.getByText('+19.0 ms')).toBeTruthy()
  expect(screen.getByRole('heading', { name: 'Isolation & protection' })).toBeTruthy()
  expect(screen.getByText(/Live Codex and Claude Code sessions not measured/)).toBeTruthy()
  expect(screen.getByRole('img', { name: /zero from December 3 to December 31, then 544 on January 1/ })).toBeTruthy()
  expect(screen.getByText('PRODUCTION BASELINE')).toBeTruthy()
  expect(screen.getByText('Production benchmark not run.')).toBeTruthy()
  expect(screen.queryByRole('link')).toBeNull()
})

test('filters benchmark cards by environment', () => {
  render(<BenchmarkPage />)

  fireEvent.click(screen.getByRole('button', { name: /Local/ }))
  expect(screen.getByRole('heading', { name: 'Gateway overhead' })).toBeTruthy()
  expect(screen.queryByRole('heading', { name: 'MCP request latency' })).toBeNull()
  expect(screen.queryByRole('heading', { name: 'npm downloads' })).toBeNull()

  fireEvent.click(screen.getByRole('button', { name: /Adoption/ }))
  expect(screen.getByRole('heading', { name: 'npm downloads' })).toBeTruthy()
  expect(screen.queryByRole('heading', { name: 'Gateway overhead' })).toBeNull()
})
