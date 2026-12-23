export type Credentials = { email: string; password: string }
export type Registration = Credentials & { name: string }
export type Session = {
  token: string
  user: { id: string; email: string; name: string; role: 'FAN' | 'ADMIN' }
}

function isSession(value: unknown): value is Session {
  if (!value || typeof value !== 'object' || !('token' in value)
      || typeof value.token !== 'string' || !value.token || !('user' in value)) return false
  const user = value.user
  return !!user && typeof user === 'object'
    && 'id' in user && typeof user.id === 'string'
    && 'email' in user && typeof user.email === 'string'
    && 'name' in user && typeof user.name === 'string'
    && 'role' in user && (user.role === 'FAN' || user.role === 'ADMIN')
}

export async function authenticate(input: Credentials | Registration, signal: AbortSignal): Promise<Session> {
  const action = 'name' in input ? 'signup' : 'login'
  const response = await fetch('/api/auth/' + action, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(input),
    signal: AbortSignal.any([signal, AbortSignal.timeout(15000)]),
    credentials: 'omit',
    redirect: 'error',
  }).catch(() => {
    throw new Error('Could not reach the server. Check your connection and try again.')
  })
  if (response.status === 401) throw new Error('Incorrect email or password.')
  if (response.status === 409) throw new Error('Email already registered. Try signing in.')
  if (response.status === 400) throw new Error('Check your details and try again.')
  if (response.ok) {
    const data: unknown = await response.json().catch(() => null)
    if (isSession(data)) return data
  }
  throw new Error('Could not complete your request. Please try again.')
}
