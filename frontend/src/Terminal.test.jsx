// @vitest-environment jsdom
import { afterEach, expect, test, vi } from 'vitest'
import { act, cleanup, render, screen } from '@testing-library/react'
import Terminal from './Terminal.jsx'

afterEach(() => {
  cleanup()
  vi.useRealTimers()
  vi.unstubAllGlobals()
})

test('types the full command in the terminal preview', () => {
  vi.useFakeTimers()
  render(<Terminal command="echo ready" />)

  const command = screen.getByLabelText('Command: echo ready')
  act(() => vi.advanceTimersByTime(250))

  expect(command.textContent).toContain('echo ready')
  expect(screen.getByLabelText('Terminal command preview')).toBeTruthy()
})
