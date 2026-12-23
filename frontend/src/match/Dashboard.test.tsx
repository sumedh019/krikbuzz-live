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

it('shows scores and figures, ignores duplicates and resumes at the last sequence after an error', async () => {
  vi.useFakeTimers()
  const first = delivery(1)
  const request = vi.fn()
    .mockResolvedValueOnce(Response.json([{ id: 'demo', ...first }]))
    .mockResolvedValueOnce(Response.json({ balls: [first] }))
    .mockRejectedValueOnce(new Error('offline'))
    .mockResolvedValueOnce(Response.json({ balls: [first, delivery(2), delivery(2)] }))
  vi.stubGlobal('fetch', request)
  render(<Dashboard />)
  expect(screen.getByText('Loading match…')).toBeTruthy()
  await act(() => vi.advanceTimersByTimeAsync(0))
  expect(screen.getByText('1/0')).toBeTruthy()
  expect(screen.getAllByText('6.00')[0]).toBeTruthy()
  expect(screen.getByText('Joe')).toBeTruthy()
  await act(() => vi.advanceTimersByTimeAsync(2000))
  expect(screen.getByRole('alert')).toBeTruthy()
  expect(screen.getByText('1/0')).toBeTruthy()
  await act(() => vi.advanceTimersByTimeAsync(2000))
  expect(request.mock.calls.slice(2).map(call => call[0])).toEqual(Array(2).fill('/api/matches/demo/balls?since=1'))
  expect(screen.queryByRole('alert')).toBeNull()
  expect(screen.getByText('2/0')).toBeTruthy()
  expect(within(screen.getByRole('list')).getAllByRole('listitem')).toHaveLength(2)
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
