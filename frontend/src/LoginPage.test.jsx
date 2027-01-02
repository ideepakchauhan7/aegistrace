// @vitest-environment jsdom
import { afterEach, expect, test, vi } from 'vitest'
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react'
import LoginPage from './LoginPage'

vi.mock('./components/LoginLetterGlitch', () => ({ default: () => null }))

afterEach(() => {
  cleanup()
  vi.unstubAllGlobals()
})

test('password recovery sends a code and returns to login after reset', async () => {
  const fetchMock = vi.fn()
    .mockResolvedValueOnce({ ok: true, json: async () => ({ message: 'Code sent' }) })
    .mockResolvedValueOnce({ ok: true, json: async () => ({ message: 'Password updated' }) })
  vi.stubGlobal('fetch', fetchMock)
  render(<LoginPage enabled onAuthenticated={vi.fn()} />)

  fireEvent.click(screen.getByRole('button', { name: 'Forgot password?' }))
  fireEvent.change(screen.getByLabelText('Email'), { target: { value: 'one@example.test' } })
  fireEvent.change(screen.getByLabelText(/New password/), { target: { value: 'new-strong-password-456' } })
  fireEvent.click(screen.getByRole('button', { name: 'Send verification code' }))
  await waitFor(() => expect(fetchMock).toHaveBeenCalledTimes(1))
  expect(fetchMock.mock.calls[0][0]).toBe('/api/v1/auth/password-reset-code')

  fireEvent.change(screen.getByLabelText('Email verification code'), { target: { value: '123456' } })
  fireEvent.click(screen.getByRole('button', { name: 'Reset password' }))
  await waitFor(() => expect(fetchMock).toHaveBeenCalledTimes(2))
  expect(fetchMock.mock.calls[1][0]).toBe('/api/v1/auth/reset-password')
  expect(JSON.parse(fetchMock.mock.calls[1][1].body)).toEqual({
    email: 'one@example.test', password: 'new-strong-password-456', code: '123456',
  })
  await waitFor(() => expect(screen.getAllByRole('button', { name: 'Log in' })).toHaveLength(2))
  expect(screen.getByText('Password updated. Sign in with your new password.')).toBeTruthy()
})
