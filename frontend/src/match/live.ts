import { useChat, type ChatMessage } from '../chat/useChat'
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
type Line = { source: 'AI' | 'FALLBACK'; text: string }
export type Commentary = Line & { type: 'commentary'; matchId: string; seq: number }

export type Ball = Omit<Match, 'id'> & {
  matchId: string; inningsId: string; over: number; ball: number; batter: string; bowler: string
  runs: number; extras: number; outcome: string; wicket: boolean; freeHit: boolean
  commentary?: Line; legalDelivery: boolean; timestamp: string; type: 'ball'
}

type Connection = 'Connecting' | 'Live' | 'Reconnecting' | 'Offline'
type State = { match: Match | null; balls: Ball[]; connection: Connection; loading: boolean }
const initial: State = { match: null, balls: [], connection: 'Connecting', loading: true }
const historySize = 24

export function append(history: Ball[], incoming: Ball[], since: number) {
  const updated = [...history]
  for (const ball of incoming) {
    if (ball.type !== 'ball' || ball.matchId !== 'demo' || !Number.isSafeInteger(ball.seq)) {
      throw new Error('Invalid match event')
    }
    if (ball.seq <= since) continue
    const score = ball.scoreboard
    if (ball.seq !== since + 1 || !score?.bowler || !score.nonStriker || !Number.isFinite(score.runRate)
      || (score.requiredRunRate !== null && !Number.isFinite(score.requiredRunRate))) {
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

function socketUrl(cursor: number) {
  const url = new URL('/ws', window.location.origin)
  url.protocol = url.protocol === 'https:' ? 'wss:' : 'ws:'
  url.searchParams.set('matchId', 'demo')
  url.searchParams.set('since', String(cursor))
  return url.toString()
}

export function useLiveMatch() {
  const [state, setState] = useState(initial)
  const chat = useChat(state.connection === 'Live')
  const mergeChat = chat.merge
  const [boardVersion, setBoardVersion] = useState(0)
  useEffect(() => {
    let match: Match | null = null
    let balls: Ball[] = []
    let socket: WebSocket | undefined
    let request: AbortController | undefined
    let timer: number | undefined
    let attempts = 0
    let historyLoaded = false
    let recovery = false

    function show(connection: Connection) {
      setState({ match, balls, connection, loading: false })
    }

    function cancel() {
      window.clearTimeout(timer)
      request?.abort()
      const previous = socket
      socket = undefined
      previous?.close()
    }

    function retry() {
      cancel()
      if (!navigator.onLine) {
        show('Offline')
        return
      }
      show('Reconnecting')
      const backoff = Math.min(15000, 500 * 2 ** attempts++)
      timer = window.setTimeout(connect, backoff * (0.5 + Math.random() / 2))
    }

    function apply(incoming: Ball[], cursor: number) {
      const updated = append(balls, incoming, cursor)
      const latest = updated.at(-1)
      if (latest && (!match || latest.seq >= match.seq)) {
        balls = updated
        match = { id: latest.matchId, seq: latest.seq, matchCycleId: latest.matchCycleId, scoreboard: latest.scoreboard }
      }
    }

    function subscribe(cursor: number) {
      const ws = new WebSocket(socketUrl(cursor))
      socket = ws
      timer = window.setTimeout(retry, 10000)
      ws.onopen = () => {
        if (socket !== ws) return
        window.clearTimeout(timer)
        show('Live')
      }
      ws.onmessage = event => {
        if (socket !== ws || !match) return
        try {
          const ball: Ball | Commentary | ChatMessage | { type: 'leaderboard'; matchId: string; version: number } = JSON.parse(event.data)
          if (ball.type === 'commentary') {
            if (ball.matchId !== match.id || !Number.isSafeInteger(ball.seq)
              || !['FALLBACK', 'AI'].includes(ball.source) || typeof ball.text !== 'string' || !ball.text.trim()) return
            // The server serializes the matching ball first. Old or overlapping updates cannot rewind it.
            balls = balls.map(row => row.seq === ball.seq && row.commentary?.source !== 'AI'
              ? { ...row, commentary: { source: ball.source, text: ball.text } } : row)
            show('Live')
            return
          }
          if (ball.type === 'chat') {
            mergeChat([ball])
            return
          }
          if (ball.type === 'leaderboard') {
            if (ball.matchId === match.id && Number.isSafeInteger(ball.version)) {
              setBoardVersion(previous => Math.max(previous, ball.version))
            }
            return
          }
          if (Number.isSafeInteger(ball.seq) && ball.seq <= match.seq) return
          apply([ball], match.seq)
          attempts = 0
          show('Live')
        } catch {
          // Never advance across a gap. Retire this socket before REST recovery.
          recovery = true
          retry()
        }
      }
      ws.onclose = ws.onerror = () => {
        if (socket === ws) retry()
      }
    }

    async function connect() {
      cancel()
      if (!navigator.onLine) {
        show('Offline')
        return
      }
      if (match) show('Reconnecting')
      request = new AbortController()
      const { signal } = request
      try {
        if (!historyLoaded) {
          const list = await get<Match[]>('/api/matches', signal)
          if (signal.aborted) return
          match = list.find(item => item.id === 'demo') ?? null
          if (!match) {
            show('Connecting')
            timer = window.setTimeout(connect, 5000)
            return
          }
          show('Connecting')
          const since = Math.max(0, match.seq - historySize)
          const history = await get<{ balls: Ball[] }>('/api/matches/demo/balls?since=' + since, signal)
          if (signal.aborted) return
          apply(history.balls, since)
          historyLoaded = true
        } else if (match && recovery) {
          const data = await get<{ balls: Ball[] }>('/api/matches/demo/balls?since=' + match.seq, signal)
          if (signal.aborted) return
          apply(data.balls, match.seq)
          recovery = false
        }
        // The server replays everything committed between our last REST read and registration.
        if (match) subscribe(match.seq)
      } catch {
        if (!signal.aborted) retry()
      }
    }

    function offline() {
      cancel()
      show('Offline')
    }
    window.addEventListener('offline', offline)
    window.addEventListener('online', connect)
    void connect()
    return () => {
      window.removeEventListener('offline', offline)
      window.removeEventListener('online', connect)
      cancel()
    }
  }, [mergeChat])
  return { ...state, boardVersion, chat }
}
