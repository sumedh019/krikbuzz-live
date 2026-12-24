// @vitest-environment jsdom
import { act, cleanup, render, screen, within } from '@testing-library/react'
import { afterEach, expect, it, vi } from 'vitest'
import { Dashboard } from './Dashboard'
import { append, type Ball } from './live'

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

  receive(ball: Ball) {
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
  vi.stubGlobal('fetch', request)
  const { unmount } = render(<Dashboard />)
  expect(screen.getByText('Connecting to match…')).toBeTruthy()
  await act(() => vi.advanceTimersByTimeAsync(0))
  expect(screen.getByText('Connecting')).toBeTruthy()
  const socket = sockets[0]
  act(() => socket.onopen?.())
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
  act(() => {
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
  act(() => sockets[1].onopen?.())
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
  render(<Dashboard />)
  expect(await screen.findByText('No simulated match available.')).toBeTruthy()
})

it('shows a disconnected state when the match endpoint fails', async () => {
  vi.stubGlobal('fetch', vi.fn().mockResolvedValue(new Response('', { status: 503 })))
  render(<Dashboard />)
  expect(await screen.findByRole('alert')).toBeTruthy()
})

it('bounds the feed and refuses to advance across a gap', () => {
  expect(append([], Array.from({ length: 30 }, (_, n) => delivery(n + 1)), 0)).toHaveLength(24)
  expect(() => append([], [delivery(2)], 0)).toThrow('Incomplete replay')
})
