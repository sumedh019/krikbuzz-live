import { useEffect, useRef, useState, type FormEvent } from 'react'
import { authenticate } from './api'
import { useAuth } from './AuthContext'

const buttonStyle = 'w-full rounded-xl bg-[#10382f] py-3 font-semibold text-white hover:bg-[#215441] disabled:cursor-wait disabled:opacity-70'
const inputStyle = 'mt-1.5 block w-full rounded-xl border border-[#b9c9bf] bg-white px-4 py-3 text-base font-normal focus:border-emerald-800'

export function Account() {
  const { session, logout } = useAuth()
  return (
    <section aria-label="Account" className="w-full max-w-md rounded-3xl border border-[#10382f1a] bg-white p-6 text-left shadow-xl shadow-emerald-950/5 sm:p-9">
      {session ? (
        <div className="space-y-4 wrap-anywhere">
          <span className="rounded-full bg-emerald-50 px-3 py-1 text-xs font-bold tracking-wider">{session.user.role}</span>
          <h2 role="status" className="text-2xl font-bold">Welcome, {session.user.name}</h2>
          <p>{session.user.email}</p>
          <p className="text-sm text-slate-600">Refreshing this page signs you out.</p>
          <button className={buttonStyle} onClick={logout}>Log out</button>
        </div>
      ) : <AuthForm />}
    </section>
  )
}

function AuthForm() {
  const { signIn } = useAuth()
  const [signup, setSignup] = useState(false)
  const [loading, setLoading] = useState(false)
  const [error, setError] = useState('')
  const [visible, setVisible] = useState(false)
  const request = useRef<AbortController | null>(null)

  useEffect(() => () => request.current?.abort(), [])

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (loading) return
    const data = new FormData(event.currentTarget)
    const email = String(data.get('email')).trim()
    const password = String(data.get('password'))
    const name = String(data.get('name') ?? '').trim()
    if (signup && (!name || !password.trim() || [...password].length < 8
        || new TextEncoder().encode(password).length > 72)) {
      setError('Enter a name and a password of at least 8 characters and at most 72 UTF-8 bytes.')
      return
    }
    const controller = new AbortController()
    request.current = controller
    setError('')
    setLoading(true)
    try {
      const result = await authenticate(signup ? { email, password, name } : { email, password }, controller.signal)
      if (!controller.signal.aborted) signIn(result)
    } catch (cause) {
      if (!controller.signal.aborted) setError(cause instanceof Error ? cause.message : 'Please try again.')
    } finally {
      if (!controller.signal.aborted) setLoading(false)
    }
  }

  return (
    <>
      <h2 className="mb-6 text-3xl font-bold tracking-tight">{signup ? 'Create account' : 'Sign in'}</h2>
      <form key={String(signup)} onSubmit={submit} aria-busy={loading}>
        <fieldset disabled={loading} className="space-y-5 text-sm font-semibold">
          {signup && (
            <label className="block">
              Name
              <input className={inputStyle} name="name" autoComplete="name" required maxLength={100} />
            </label>
          )}
          <label className="block">
            Email
            <input className={inputStyle} name="email" type="email" autoComplete="email" required maxLength={254} />
          </label>
          <div>
            <label htmlFor="password">Password</label>
            <div className="relative">
              <input className={inputStyle + ' pr-20'} id="password" name="password" type={visible ? 'text' : 'password'}
                autoComplete={signup ? 'new-password' : 'current-password'} required
                aria-describedby={signup ? 'password-help' : undefined} />
              <button type="button" className="absolute inset-y-0 right-0 px-4 text-emerald-800"
                aria-label={visible ? 'Hide password' : 'Show password'} onClick={() => setVisible(!visible)}>
                {visible ? 'Hide' : 'Show'}
              </button>
            </div>
            {signup && <p id="password-help" className="mt-2 text-xs font-normal text-slate-600">At least 8 characters, up to 72 UTF-8 bytes.</p>}
          </div>
          {error && <p role="alert" className="text-red-800">{error}</p>}
          <button type="submit" className={buttonStyle + ' text-base'}>
            {loading ? 'Please wait…' : signup ? 'Create account' : 'Sign in'}
          </button>
        </fieldset>
      </form>
      <p className="mt-5 text-center text-sm text-slate-600">
        {signup ? 'Already registered? ' : 'New to Krikbuzz? '}
        <button disabled={loading} className="font-bold text-emerald-800 hover:underline" onClick={() => {
          setSignup(!signup)
          setVisible(false)
          setError('')
        }}>
          {signup ? 'Sign in' : 'Create account'}
        </button>
      </p>
    </>
  )
}
