import { afterEach, expect, it, vi } from 'vitest'
import { checkHealth } from './health'

afterEach(() => {
  vi.unstubAllGlobals()
})

it('checks the public health endpoint without caching', async () => {
  const request = vi.fn().mockResolvedValue(Response.json({ status: 'ok' }))
  vi.stubGlobal('fetch', request)
  expect(await checkHealth(new AbortController().signal)).toBe('connected')
  expect(request).toHaveBeenCalledWith('/api/health', expect.objectContaining({ cache: 'no-store' }))
})

it.each([
  Response.json({ status: 'ok' }, { status: 503 }),
  Response.json({ status: 'error' }),
  new Response('<html>'),
])('reports offline for an unhealthy or invalid response %#', async response => {
  vi.stubGlobal('fetch', vi.fn().mockResolvedValue(response))
  expect(await checkHealth(new AbortController().signal)).toBe('offline')
})

it('handles a network failure', async () => {
  vi.stubGlobal('fetch', vi.fn().mockRejectedValue(new TypeError('Network error')))
  expect(await checkHealth(new AbortController().signal)).toBe('offline')
})
