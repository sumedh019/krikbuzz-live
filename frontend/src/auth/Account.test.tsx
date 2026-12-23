// @vitest-environment jsdom
import { cleanup, render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, expect, it, vi } from 'vitest'
import { Account } from './Account'
import { AuthProvider } from './AuthContext'

const profile = { id: crypto.randomUUID(), name: 'Sam', email: 'sam@example.com', role: 'FAN' }
const password = crypto.randomUUID()
const token = crypto.randomUUID()

afterEach(() => {
  cleanup()
  vi.unstubAllGlobals()
})

function setup(response: Response) {
  const fetch = vi.fn().mockResolvedValue(response)
  vi.stubGlobal('fetch', fetch)
  render(<AuthProvider><Account /></AuthProvider>)
  return { user: userEvent.setup(), fetch }
}

it('creates an account and clears the session on logout', async () => {
  const { user, fetch } = setup(Response.json({ token, user: profile }))
  await user.click(screen.getByRole('button', { name: 'Create account' }))
  await user.type(screen.getByLabelText('Name'), profile.name)
  await user.type(screen.getByLabelText('Email'), profile.email)
  await user.type(screen.getByLabelText('Password'), password)
  await user.click(screen.getByRole('button', { name: 'Create account' }))
  expect(fetch).toHaveBeenCalledWith('/api/auth/signup', expect.objectContaining({
    method: 'POST', body: JSON.stringify({ email: profile.email, password, name: profile.name }),
  }))
  expect(await screen.findByText('Welcome, Sam')).toBeTruthy()
  expect(screen.getByText('FAN')).toBeTruthy()
  expect(localStorage.length + sessionStorage.length).toBe(0)
  await user.click(screen.getByRole('button', { name: 'Log out' }))
  expect(screen.queryByText(profile.email)).toBeNull()
  expect(screen.getByRole('button', { name: 'Sign in' })).toBeTruthy()
})

it('signs in from the keyboard', async () => {
  const { user, fetch } = setup(Response.json({ token, user: profile }))
  await user.type(screen.getByLabelText('Email'), profile.email)
  await user.type(screen.getByLabelText('Password'), password + '{Enter}')
  expect(fetch).toHaveBeenCalledWith('/api/auth/login', expect.objectContaining({
    body: JSON.stringify({ email: profile.email, password }),
  }))
  expect(await screen.findByText(profile.email)).toBeTruthy()
  expect(screen.queryByText(token)).toBeNull()
})

it('displays a generic login error and allows retry', async () => {
  const { user } = setup(new Response('internal details', { status: 401 }))
  await user.type(screen.getByLabelText('Email'), profile.email)
  await user.type(screen.getByLabelText('Password'), password)
  await user.click(screen.getByRole('button', { name: 'Sign in' }))
  expect((await screen.findByRole('alert')).textContent).toBe('Incorrect email or password.')
  expect(screen.queryByRole('button', { name: 'Log out' })).toBeNull()
  expect((screen.getByRole('button', { name: 'Sign in' }) as HTMLButtonElement).disabled).toBe(false)
})

it('blocks oversized multibyte passwords before signup', async () => {
  const { user, fetch } = setup(Response.json({}))
  await user.click(screen.getByRole('button', { name: 'Create account' }))
  await user.type(screen.getByLabelText('Name'), profile.name)
  await user.type(screen.getByLabelText('Email'), profile.email)
  await user.type(screen.getByLabelText('Password'), 'é'.repeat(37) + '{Enter}')
  expect((await screen.findByRole('alert')).textContent).toContain('72 UTF-8 bytes')
  expect(fetch).not.toHaveBeenCalled()
})
