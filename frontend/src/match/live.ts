import { useEffect, useState } from 'react'

type Batter = { id: number; name: string; runs: number; balls: number; fours: number; sixes: number }
type Bowler = { id: number; name: string; legalBalls: number; runs: number; wickets: number }

export type Score = {
  inningsId: string; innings: number; battingTeam: string; bowlingTeam: string
  runs: number; wickets: number; legalBalls: number; overs: string; extras: number
  runRate: number; requiredRunRate: number | null; target: number | null
  striker: Batter | null; nonStriker: Batter; bowler: Bowler
  freeHit: boolean; inningsComplete: boolean; result: string | null
}

export type Match = { id: string; seq: number; matchCycleId: number; scoreboard: Score }
export type Ball = Omit<Match, 'id'> & {
  matchId: string; inningsId: string; over: number; ball: number; batter: string; bowler: string
  runs: number; extras: number; outcome: string; wicket: boolean; freeHit: boolean
  legalDelivery: boolean; timestamp: string; type: 'ball'
}

type State = { match: Match | null; balls: Ball[]; error: boolean; loading: boolean }
const initial: State = { match: null, balls: [], error: false, loading: true }
const historySize = 24

export function append(history: Ball[], incoming: Ball[], since: number) {
  const updated = [...history]
  for (const ball of incoming) {
    if (ball.seq <= since) continue
    if (ball.type !== 'ball' || ball.matchId !== 'demo' || ball.seq !== since + 1 || !ball.scoreboard) {
      throw new Error('Incomplete replay')
    }
    updated.push(ball)
    since = ball.seq
  }
  return updated.slice(-historySize)
}

async function get<T>(path: string, signal: AbortSignal): Promise<T> {
  const response = await fetch(path, { cache: 'no-store', signal: AbortSignal.any([signal, AbortSignal.timeout(8000)]) })
  if (!response.ok) throw new Error('Match unavailable')
  return response.json()
}

export function useLiveMatch() {
  const [state, setState] = useState(initial)
  useEffect(() => {
    const controller = new AbortController()
    let timer: number
    let match: Match | null = null
    let balls: Ball[] = []
    let cursor = 0
    async function poll() {
      const { signal } = controller
      try {
        if (!match) {
          const list = await get<Match[]>('/api/matches', signal)
          match = list.find(item => item.id === 'demo') ?? null
          if (!match) {
            if (!signal.aborted) setState({ ...initial, loading: false })
            return
          }
          cursor = Math.max(0, match.seq - historySize)
        }
        const data = await get<{ balls: Ball[] }>('/api/matches/demo/balls?since=' + cursor, signal)
        balls = append(balls, data.balls, cursor)
        const latest = balls.at(-1)
        if (latest) {
          cursor = latest.seq
          match = { id: latest.matchId, seq: latest.seq, matchCycleId: latest.matchCycleId, scoreboard: latest.scoreboard }
        }
        if (!signal.aborted) setState({ match, balls, error: false, loading: false })
      } catch {
        if (!signal.aborted) setState({ match, balls, error: true, loading: false })
      } finally {
        // Single flight, including during reconnect. The cursor only moves after a contiguous response.
        if (!signal.aborted) timer = window.setTimeout(poll, 2000)
      }
    }
    void poll()
    return () => {
      controller.abort()
      window.clearTimeout(timer)
    }
  }, [])
  return state
}
