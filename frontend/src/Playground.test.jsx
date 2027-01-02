// @vitest-environment jsdom
import { afterEach, expect, test, vi } from 'vitest'
import { cleanup, render, screen, within } from '@testing-library/react'
import Playground from './Playground.jsx'

afterEach(() => {
  cleanup()
  vi.restoreAllMocks()
})

test('shows the seven-step demo overview with the first step highlighted', () => {
  const { container } = render(<Playground busy={false} startGuest={() => Promise.resolve({ ok: true })} scenario={vi.fn()} />)

  const stepList = screen.getByRole('list', { name: 'Seven live demo steps' })
  expect(within(stepList).getAllByRole('listitem')).toHaveLength(7)
  expect(within(stepList).getByText('Verify credentials')).toBeTruthy()
  expect(within(stepList).getAllByText('Up next')).toHaveLength(7)
  expect(stepList.querySelector('.journey-node.current')).toBeTruthy()
  expect(screen.getByRole('button', { name: /Run step 1/ }).disabled).toBe(true)
  expect(container.querySelector('.story-page').firstElementChild.classList.contains('live-demo-background')).toBe(true)
  expect(container.querySelectorAll('.live-demo-flow-path')).toHaveLength(24)
  expect(container.querySelector('.live-demo-flow-path').getAttribute('d')).toContain('865 350')
  expect(container.querySelector('.live-demo-flow-hub')).toBeNull()
  expect(container.querySelectorAll('.live-demo-flow-particle animateMotion')).toHaveLength(24)
})

test('draws an animated beam through the journey steps', () => {
  vi.spyOn(HTMLElement.prototype, 'getBoundingClientRect').mockImplementation(function () {
    if (this.classList.contains('journey-viewport')) {
      return { left: 0, top: 0, width: 740, height: 90 }
    }
    if (this.classList.contains('journey-node')) {
      const position = Array.from(document.querySelectorAll('.journey-node')).indexOf(this)
      return { left: 20 + position * 100, top: 20, width: 80, height: 50 }
    }
    return { left: 0, top: 0, width: 0, height: 0 }
  })

  const { container } = render(<Playground busy={false} startGuest={() => Promise.resolve({ ok: true })} scenario={vi.fn()} />)

  const beam = container.querySelector('.journey-beam')
  expect(beam).toBeTruthy()
  expect(beam.querySelectorAll('path')).toHaveLength(2)
  expect(beam.querySelector('.journey-beam-pulse').getAttribute('d')).toContain('L 160 45')
})
