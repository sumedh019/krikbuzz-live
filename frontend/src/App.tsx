import { Account } from './auth/Account'
import { useEffect, useState } from 'react'
import { checkHealth } from './health'
import ball from './ball.svg'

const states = {
  checking: { label: 'Checking backend…', dot: 'bg-amber-500' },
  connected: { label: 'Backend connected', dot: 'bg-emerald-600' },
  offline: { label: 'Backend unavailable', dot: 'bg-red-600' },
}

export function App() {
  const [status, setStatus] = useState<keyof typeof states>('checking')
  const [attempt, setAttempt] = useState(0)

  useEffect(() => {
    const controller = new AbortController()
    async function refresh() {
      const result = await checkHealth(controller.signal)
      if (!controller.signal.aborted) setStatus(result)
    }
    void refresh()
    const timer = window.setInterval(refresh, 15000)
    return () => {
      controller.abort()
      window.clearInterval(timer)
    }
  }, [attempt])

  return (
    <main className="flex min-h-dvh flex-col items-center justify-center gap-7 px-4 py-8 lg:flex-row lg:gap-24 text-center text-[#10382f]">
      <div>
        <img src={ball} alt="" className="mx-auto mb-3 w-16 lg:mb-7 lg:w-36" />
        <p className="font-mono text-xs font-bold tracking-[.24em] uppercase">Cricket match centre</p>
        <h1 className="mt-3 text-[clamp(2rem,8vw,5rem)] leading-none font-black tracking-[-.075em]">
          Krikbuzz <em className="font-serif font-normal text-[#c73d24]">Live</em>
        </h1>
        <div className="mx-auto mt-4 lg:mt-9 flex w-fit items-center gap-2 rounded-full border border-black/10 bg-white/80 py-1 pr-1 pl-5 shadow-sm">
          <span aria-hidden="true" className={`size-2.5 rounded-full ${states[status].dot}`} />
          <span role="status" className="text-sm font-medium">{states[status].label}</span>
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
      </div>
      <Account />
    </main>
  )
}
