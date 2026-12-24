import { Account } from './auth/Account'
import { useEffect, useRef, useState } from 'react'
import { checkHealth } from './health'
import { Dashboard } from './match/Dashboard'
import { useAuth } from './auth/AuthContext'
import ball from './ball.svg'

const states = {
  checking: { compact: 'Checking', label: 'Checking backend…', dot: 'bg-amber-500' },
  connected: { compact: 'Online', label: 'Backend connected', dot: 'bg-emerald-600' },
  offline: { compact: 'Offline', label: 'Backend unavailable', dot: 'bg-red-600' },
}

export function App() {
  const { session } = useAuth()
  const modal = useRef<HTMLDialogElement>(null)
  const [status, setStatus] = useState<keyof typeof states>('checking')
  const [attempt, setAttempt] = useState(0)

  useEffect(() => {
    const controller = new AbortController()
    async function refresh() {
      const result = await checkHealth(controller.signal)
      if (!controller.signal.aborted) setStatus(navigator.onLine ? result : 'offline')
    }
    void refresh()
    function offline() { setStatus('offline') }
    window.addEventListener('offline', offline)
    window.addEventListener('online', refresh)
    return () => {
      controller.abort()
      window.removeEventListener('offline', offline)
      window.removeEventListener('online', refresh)
    }
  }, [attempt])

  return (
    <>
      <header className="site-header">
        <div className="wrap bar">
          <div className="brand"><img src={ball} alt="" />Krikbuzz <em>Live</em></div>
          <div className="connection" title={states[status].label}>
            <span aria-hidden="true" className={`size-2.5 rounded-full ${states[status].dot}`} />
            <span role="status" className="connection-label">{states[status].label}</span>
            <span aria-hidden="true" className="compact-health">{states[status].compact}</span>
            <button
              aria-label="Check backend again"
              title="Check backend again"
              disabled={status === 'checking'}
              onClick={() => {
                setStatus('checking')
                setAttempt(value => value + 1)
              }}
              className="grid size-11 cursor-pointer place-items-center rounded-full hover:bg-emerald-50 focus-visible:outline-2 disabled:cursor-wait"
            >
              <svg aria-hidden="true" width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2">
                <path d="M20 10a8 8 0 1 0 0 5M20 4v6h-6" />
              </svg>
            </button>
          </div>
          <button className="account-button" onClick={() => modal.current?.showModal()}>
            {session ? session.user.name : 'Sign in'}
          </button>
        </div>
      </header>
      <dialog ref={modal} aria-label="Account" className="account-dialog">
        <button className="close" aria-label="Close account" onClick={() => modal.current?.close()}>×</button>
        <Account />
      </dialog>
      <Dashboard session={session} signIn={() => modal.current?.showModal()} />
    </>
  )
}
