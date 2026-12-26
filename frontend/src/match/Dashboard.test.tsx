// @vitest-environment jsdom
import { act, cleanup, render, screen, within } from '@testing-library/react'
import { afterEach, expect, it, vi } from 'vitest'
import userEvent from '@testing-library/user-event'
import type { ChatMessage } from '../chat/useChat'
import { Dashboard } from './Dashboard'
import { append, type Ball, type Commentary } from './live'

function delivery(seq: number): Ball {
  return {
    seq, matchId: 'demo', matchCycleId: 1, inningsId: 'first', type: 'ball',
    over: 1, ball: seq, runs: 1, extras: 0, outcome: 'SINGLE', wicket: false,
    freeHit: false, batter: 'Sam', bowler: 'Jack', legalDelivery: true, timestamp: new Date().toISOString(),
    scoreboard: {
      battingTeam: 'India', bowlingTeam: 'Australia', innings: 1, inningsId: 'first',
      runs: seq, wickets: 0, overs: '0.' + seq, legalBalls: seq, runRate: 6,
      requiredRunRate: null, target: null, result: null, extras: 0, freeHit: false, inningsComplete: false,
      striker: { id: 1, name: 'Sam', runs: seq, balls: seq, fours: 0, sixes: 0 },
      nonStriker: { id: 2, name: 'Joe', runs: 0, balls: 0, fours: 0, sixes: 0 },
      bowler: { id: 3, name: 'Jack', legalBalls: seq, runs: seq, wickets: 0 },
    },
  }
}

afterEach(() => {
  cleanup()
  vi.unstubAllGlobals()
  vi.useRealTimers()
})

class FakeSocket {
  url: string
  onopen?: () => void
  onclose?: () => void
  onmessage?: (event: { data: string }) => void
  close = vi.fn()

  constructor(url: string) {
    this.url = url
    sockets.push(this)
  }

  receive(ball: Ball | Commentary | ChatMessage | { type: 'leaderboard'; matchId: string; version: number }) {
    this.onmessage?.({ data: JSON.stringify(ball) })
  }
}

const sockets: FakeSocket[] = []

async function start(history = [delivery(1)]) {
  sockets.length = 0
  vi.useFakeTimers()
  vi.stubGlobal('WebSocket', FakeSocket)
  const request = vi.fn()
    .mockResolvedValueOnce(Response.json([{ id: 'demo', ...delivery(1) }]))
    .mockResolvedValueOnce(Response.json({ balls: history }))
  vi.stubGlobal('fetch', (path: string, options: RequestInit) => {
    if (path.includes('/chat')) return Promise.resolve(Response.json({ messages: [], hasMore: false }))
    if (path.endsWith('/predictions')) return Promise.resolve(Response.json({ windows: [], predictions: [] }))
    if (path.endsWith('/leaderboard')) return Promise.resolve(Response.json({ version: 0, entries: [] }))
    return request(path, options)
  })
  const { unmount } = render(<Dashboard session={null} signIn={vi.fn()} />)
  expect(screen.getByText('Connecting to match…')).toBeTruthy()
  await act(() => vi.advanceTimersByTimeAsync(0))
  expect(screen.getByText('Connecting')).toBeTruthy()
  const socket = sockets[0]
  await act(async () => socket.onopen?.())
  expect(screen.getByText('Live')).toBeTruthy()
  return { socket, request, unmount }
}

it('subscribes after the newest bootstrap ball, updates figures once and stops polling', async () => {
  const { socket, request, unmount } = await start([delivery(1), delivery(2)])
  expect(socket.url).toBe('ws://' + location.host + '/ws?matchId=demo&since=2')
  expect(screen.getByText('2/0')).toBeTruthy()
  expect(screen.getAllByText('6.00')[0]).toBeTruthy()
  expect(screen.getByText('Joe')).toBeTruthy()
  act(() => {
    socket.receive(delivery(3))
    socket.receive(delivery(3))
    socket.receive(delivery(2))
  })
  expect(screen.getByText('3/0')).toBeTruthy()
  const figures = (name: RegExp) => within(screen.getByRole('row', { name }))
    .getAllByRole('cell').map(cell => cell.textContent)
  expect(figures(/Sam/)).toEqual(['3', '3', '0', '0', '100.0'])
  expect(figures(/Jack/)).toEqual(['0.3', '3', '0', '6.00'])
  expect(within(screen.getByRole('list')).getAllByRole('listitem')).toHaveLength(3)
  await act(() => vi.advanceTimersByTimeAsync(30000))
  expect(request).toHaveBeenCalledTimes(2)
  unmount()
  expect(socket.close).toHaveBeenCalledOnce()
  window.dispatchEvent(new Event('online'))
  await act(() => vi.advanceTimersByTimeAsync(20000))
  expect(sockets).toHaveLength(1)
})

it('retains score on disconnect and processes replay from the last accepted sequence', async () => {
  const { socket, request } = await start()
  act(() => {
    socket.receive(delivery(2))
    socket.onclose?.()
  })
  expect(screen.getByText('Reconnecting')).toBeTruthy()
  expect(screen.getByRole('alert')).toBeTruthy()
  expect(screen.getByText('2/0')).toBeTruthy()
  await act(() => vi.advanceTimersByTimeAsync(500))
  expect(sockets[1].url).toMatch(/since=2$/)
  await act(async () => {
    sockets[1].onopen?.()
    sockets[1].receive(delivery(3))
    sockets[1].receive(delivery(4))
  })
  expect(screen.getByText('4/0')).toBeTruthy()
  expect(screen.queryByRole('alert')).toBeNull()
  expect(request).toHaveBeenCalledTimes(2)
})

it('retires an out-of-order stream and uses REST to repair a gap before resubscribing', async () => {
  const { socket, request } = await start()
  request.mockResolvedValueOnce(Response.json({ balls: [delivery(2), delivery(3)] }))
  act(() => {
    socket.receive(delivery(3))
    socket.receive(delivery(2))
  })
  expect(socket.close).toHaveBeenCalledOnce()
  expect(screen.getByText('1/0')).toBeTruthy()
  await act(() => vi.advanceTimersByTimeAsync(500))
  expect(request.mock.calls[2][0]).toBe('/api/matches/demo/balls?since=1')
  expect(sockets[1].url).toMatch(/since=3$/)
  await act(async () => sockets[1].onopen?.())
  expect(screen.getByText('3/0')).toBeTruthy()
  expect(screen.getAllByRole('listitem')).toHaveLength(3)
})

it('waits for the network before reconnecting and cancels delayed retries on unmount', async () => {
  const { socket, unmount } = await start()
  act(() => window.dispatchEvent(new Event('offline')))
  expect(screen.getByText('Offline')).toBeTruthy()
  expect(socket.close).toHaveBeenCalledOnce()
  await act(() => vi.advanceTimersByTimeAsync(20000))
  expect(sockets).toHaveLength(1)
  act(() => window.dispatchEvent(new Event('online')))
  expect(sockets[1].url).toMatch(/since=1$/)
  act(() => sockets[1].onclose?.())
  unmount()
  await act(() => vi.advanceTimersByTimeAsync(20000))
  expect(sockets).toHaveLength(2)
})

it('handles an empty match list', async () => {
  vi.stubGlobal('fetch', vi.fn().mockResolvedValue(Response.json([])))
  render(<Dashboard session={null} signIn={vi.fn()} />)
  expect(await screen.findByText('No simulated match available.')).toBeTruthy()
})

it('shows a disconnected state when the match endpoint fails', async () => {
  vi.stubGlobal('fetch', vi.fn().mockResolvedValue(new Response('', { status: 503 })))
  render(<Dashboard session={null} signIn={vi.fn()} />)
  expect(await screen.findByRole('alert')).toBeTruthy()
})

it('bounds the feed and refuses to advance across a gap', () => {
  expect(append([], Array.from({ length: 30 }, (_, n) => delivery(n + 1)), 0)).toHaveLength(24)
  expect(() => append([], [delivery(2)], 0)).toThrow('Incomplete replay')
})

const next = { matchCycleId: 1, innings: 1, over: 2 }
const chase = { matchCycleId: 1, innings: 2, over: 1 }
const submitted = { ...next, id: 'pick', bucket: '6-10', status: 'PENDING', points: 0 }
const row = { name: 'Fan', rank: 1, settled: 1, correct: 1, points: 10, mine: true }
const fan = { user: { id: 'one', name: 'Fan', email: 'fan@example.com', role: 'FAN' as const }, token: crypto.randomUUID() }

async function openPanels(signedIn = true, chat?: (url: string, init: RequestInit) => Promise<Response>) {
  sockets.length = 0
  const state = {
    predictions: { windows: [next, chase], predictions: [] as (typeof submitted & { actualBucket?: string })[] },
    entries: [] as typeof row[], conflict: false,
  }
  const fetch = vi.fn(async (path: string, init: RequestInit) => {
    if (path === '/api/matches') return Response.json([{ id: 'demo', ...delivery(1) }])
    if (path.includes('/balls?')) return Response.json({ balls: [delivery(1)] })
    if (path.includes('/chat')) return chat?.(path, init) ?? Response.json({ messages: [], hasMore: false })
    if (path.endsWith('/leaderboard')) return Response.json({ entries: state.entries })
    if (init.method === 'POST') {
      if (state.conflict) {
        state.predictions.windows = [chase]
        return new Response(null, { status: 409 })
      }
      state.predictions.predictions = [submitted]
      return Response.json(submitted)
    }
    return Response.json(state.predictions)
  })
  vi.stubGlobal('fetch', fetch)
  vi.stubGlobal('WebSocket', FakeSocket)
  const signIn = vi.fn()
  render(<Dashboard session={signedIn ? fan : null} signIn={signIn} />)
  await screen.findByText('Connecting')
  const socket = sockets[0]
  await act(async () => socket.onopen?.())
  return { user: userEvent.setup(), state, socket, fetch, signIn }
}

it('keeps the match public and offers sign-in before prediction', async () => {
  const { signIn, user } = await openPanels(false)
  expect(screen.getByText('1/0')).toBeTruthy()
  expect(screen.getByText(/first settled predictions/)).toBeTruthy()
  await user.click(screen.getByText('Sign in to predict'))
  expect(signIn).toHaveBeenCalledOnce()
})

it('sends a cycle-bound authenticated choice, shows the lock and refreshes rankings independently', async () => {
  const { user, state, fetch, socket } = await openPanels()
  await user.click(screen.getByRole('radio', { name: '6-10' }))
  await user.click(screen.getByText('Submit prediction'))
  expect(fetch).toHaveBeenCalledWith('/api/matches/demo/predictions', expect.objectContaining({
    method: 'POST', body: JSON.stringify({ ...next, bucket: '6-10' }),
    headers: expect.objectContaining({ Authorization: 'Bearer ' + fan.token }),
  }))
  expect(await screen.findByText('Submitted · 6-10')).toBeTruthy()
  state.predictions.windows = [{ ...next, over: 3 }, chase]
  await act(async () => socket.receive({ ...delivery(2), over: 2 }))
  expect(screen.getByText('Locked')).toBeTruthy()
  state.predictions.predictions = [{ ...submitted, status: 'SETTLED', points: 10, actualBucket: '6-10' }]
  state.entries = [row]
  await act(async () => socket.receive({ type: 'leaderboard', matchId: 'demo', version: 1 }))
  expect(screen.getByText('Your rank #1 · 10 pts')).toBeTruthy()
  expect(screen.getByText('Settled · 6-10 · +10 pts')).toBeTruthy()
  const calls = fetch.mock.calls.length
  await act(async () => {
    socket.receive({ type: 'leaderboard', matchId: 'demo', version: 1 })
    socket.receive({ ...delivery(3), over: 2 })
  })
  expect(fetch.mock.calls.length).toBe(calls)
  expect(screen.getByText('3/0')).toBeTruthy()
  expect(socket.close).not.toHaveBeenCalled()
})

it('handles a conflict without resubmitting the old choice for another over', async () => {
  const { state, user } = await openPanels()
  state.conflict = true
  await user.click(screen.getByRole('radio', { name: '0-5' }))
  await user.click(screen.getByText('Submit prediction'))
  expect(await screen.findByText(/Over locked or already submitted/)).toBeTruthy()
  expect((screen.getByLabelText('Prediction window') as HTMLSelectElement).value).toBe('1/2/1')
  expect((screen.getByText('Submit prediction') as HTMLButtonElement).disabled).toBe(true)
})

it('reloads private predictions and public standings when the socket reopens', async () => {
  const { state } = await openPanels()
  act(() => window.dispatchEvent(new Event('offline')))
  state.predictions = { windows: [chase], predictions: [{ ...submitted, status: 'VOID' }] }
  state.entries = [row]
  act(() => window.dispatchEvent(new Event('online')))
  await act(async () => sockets[1].onopen?.())
  expect(screen.getByText('Void · 0 pts')).toBeTruthy()
  expect(screen.getByText('Your rank #1 · 10 pts')).toBeTruthy()
})

function comment(id: number): ChatMessage {
  return { type: 'chat', matchId: 'demo', id, timestamp: new Date().toISOString(),
    name: 'Cricket Fan', text: 'Message ' + id }
}

it('renders public chat as text and opens sign-in for guests', async () => {
  const { socket, user, signIn } = await openPanels(false)
  act(() => socket.receive({ ...comment(1), text: '<img src=x onerror=alert(1)>' }))
  const log = screen.getByRole('log')
  expect(log.querySelector('img')).toBeNull()
  expect(within(log).getByText('<img src=x onerror=alert(1)>')).toBeTruthy()
  expect(within(log).getByText('Cricket Fan')).toBeTruthy()
  expect(log.querySelector('time')).toBeTruthy()
  expect(screen.queryByRole('textbox', { name: 'Chat message' })).toBeNull()
  await user.click(screen.getByText('Sign in to chat'))
  expect(signIn).toHaveBeenCalledOnce()
})

it('authenticates the send, waits for acceptance and merges a socket echo once', async () => {
  let finish!: (response: Response) => void
  const chat = vi.fn(async (_url: string, init: RequestInit) => {
    if (init.method === 'POST') return new Promise<Response>(resolve => { finish = resolve })
    return Response.json({ messages: [], hasMore: false })
  })
  const { user, socket } = await openPanels(true, chat)
  const input = screen.getByLabelText('Chat message') as HTMLInputElement
  await user.type(input, 'Message 1{Enter}')
  expect(chat).toHaveBeenCalledWith('/api/matches/demo/chat', expect.objectContaining({
    method: 'POST', body: '{"text":"Message 1"}',
    headers: expect.objectContaining({ Authorization: 'Bearer ' + fan.token }),
  }))
  expect(screen.getByText('Sending…')).toBeTruthy()
  expect(screen.queryByText('Message 1')).toBeNull()
  await act(async () => {
    socket.receive(comment(1))
    finish(Response.json(comment(1)))
  })
  expect(screen.getAllByText('Message 1')).toHaveLength(1)
  expect(input.value).toBe('')
})

it.each([[422, 'blocked by moderation'], [429, 'Try again in 4s'], [503, 'Moderation is unavailable']] as const)(
  'keeps rejected text in the composer and reports HTTP %i', async (status, hint) => {
    const { user } = await openPanels(true, async (_url, init) => init.method === 'POST'
      ? new Response(null, { status, headers: { 'Retry-After': '4' } })
      : Response.json({ messages: [], hasMore: false }))
    const input = screen.getByLabelText('Chat message') as HTMLInputElement
    await user.type(input, 'My draft{Enter}')
    expect((await screen.findByRole('alert')).textContent).toContain(hint)
    expect(input.value).toBe('My draft')
    expect(screen.getByRole('log').textContent).not.toContain(input.value)
  })

it('paginates missed chat independently on reconnect and deduplicates a racing live message', async () => {
  const chat = vi.fn(async (url: string) => {
    if (url.endsWith('after=3')) return Response.json({ messages: [comment(4)], hasMore: false })
    if (url.endsWith('after=1')) return Response.json({ messages: [comment(2), comment(3)], hasMore: true })
    return Response.json({ messages: [comment(1)], hasMore: false })
  })
  const { socket } = await openPanels(true, chat)
  act(() => {
    socket.receive(delivery(2))
    window.dispatchEvent(new Event('offline'))
  })
  act(() => window.dispatchEvent(new Event('online')))
  expect(sockets[1].url).toMatch(/since=2$/)
  await act(async () => {
    sockets[1].onopen?.()
    sockets[1].receive(comment(4))
    sockets[1].receive(delivery(3))
  })
  expect(chat.mock.calls.map(call => call[0])).toEqual(['', '?after=1', '?after=3'].map(s => '/api/matches/demo/chat' + s))
  expect(within(screen.getByRole('log')).getAllByText(/^Message /).map(p => p.textContent))
    .toEqual(['Message 1', 'Message 2', 'Message 3', 'Message 4'])
  expect(screen.getByText('3/0')).toBeTruthy()
  expect(sockets[1].close).not.toHaveBeenCalled()
})

it('upgrades the right delivery after reconnect without moving the ball cursor or downgrading AI', async () => {
  const { socket } = await start([{ ...delivery(1), commentary: { source: 'AI', text: 'A single.' } }])
  expect(screen.getByText('A single.')).toBeTruthy()
  act(() => {
    socket.receive(delivery(2))
    socket.receive(delivery(3))
    socket.onclose?.()
  })
  expect(screen.getAllByText('Fallback')).toHaveLength(2)
  await act(() => vi.advanceTimersByTimeAsync(500))
  expect(sockets[1].url).toMatch(/since=3$/)
  const line: Commentary = { type: 'commentary', seq: 2, matchId: 'demo', source: 'AI', text: 'Sam takes a single.' }
  act(() => {
    sockets[1].onopen?.()
    sockets[1].receive(line)
    sockets[1].receive(line)
    sockets[1].receive({ ...line, source: 'FALLBACK', text: 'Old' })
    sockets[1].receive({ ...line, matchId: 'another', seq: 3, text: 'Wrong' })
    sockets[1].receive(delivery(4))
  })
  const feed = screen.getAllByRole('listitem')
  expect(feed).toHaveLength(4)
  expect(feed[2].textContent).toContain('Sam takes a single.')
  expect(screen.getAllByText('AI')).toHaveLength(2)
  expect(screen.getByText('4/0')).toBeTruthy()
  expect(sockets[1].close).not.toHaveBeenCalled()
})

it('offers sign-in before asking', async () => {
  const { user, signIn } = await openPanels(false)
  await user.click(screen.getByText('Sign in to ask'))
  expect(signIn).toHaveBeenCalledOnce()
  expect(screen.queryByLabelText('Match question')).toBeNull()
})

it('sends an authenticated suggested question and retains the answer snapshot', async () => {
  const { user, fetch } = await openPanels()
  let resolve!: (response: Response) => void
  fetch.mockReturnValueOnce(new Promise<Response>(done => { resolve = done }))
  await user.click(screen.getByText('Who is the top scorer?'))
  await user.keyboard('{Enter}')
  expect(screen.getByText('Checking match records…')).toBeTruthy()
  const [url, options] = fetch.mock.calls.at(-1)!
  expect(url).toBe('/api/matches/demo/ask')
  expect(options.headers).toMatchObject({ Authorization: 'Bearer ' + fan.token })
  expect(JSON.parse(String(options.body))).toEqual({ question: 'Who is the top scorer?' })
  await act(async () => resolve(Response.json({ answer: 'Match 1 · Innings 1 · Ball #1 — Sam (1 off 1).' })))
  expect(within(screen.getByRole('region', { name: 'Ask the Match' })).getByText(/Ball #1/)).toBeTruthy()
})

it.each([[200, 'I can only answer supported questions'], [200, 'Unavailable for match 1'],
  [503, 'temporarily unavailable'], [429, 'three seconds']] as const)('handles ask response %i %s', async (status, text) => {
  const { user, fetch } = await openPanels()
  fetch.mockResolvedValueOnce(Response.json({ answer: text }, { status }))
  await user.type(screen.getByLabelText('Match question'), 'Target?{Enter}')
  expect(within(screen.getByRole('region', { name: 'Ask the Match' })).getByText(new RegExp(text))).toBeTruthy()
})

it('keeps conversational phrasing and distinguishes clarifications from verified facts', async () => {
  const { user, fetch } = await openPanels()
  const panel = within(screen.getByRole('region', { name: 'Ask the Match' }))
  const text = 'How did Dev do, and did anyone clear the ropes?'
  fetch.mockResolvedValueOnce(Response.json({
    answer: 'Please clarify which player you mean: Kiran Dev or Dev Batra?\nMatch 1 · Innings 1 · Ball #8 — 2 sixes.',
  }))
  await user.type(panel.getByLabelText('Match question'), text + '{Enter}')
  expect(JSON.parse(String(fetch.mock.calls.at(-1)![1].body))).toEqual({ question: text })
  expect(panel.getByText(/Please clarify/).textContent).not.toContain('Match records')
  expect(panel.getByText(/2 sixes/).textContent).toContain('Match records')
  await user.click(panel.getByText('Who hit the last six?'))
  expect(panel.queryByText(/Please clarify/)).toBeNull()
})
