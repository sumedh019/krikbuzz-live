export async function checkHealth(signal: AbortSignal): Promise<'connected' | 'offline'> {
  try {
    const response = await fetch('/api/health', {
      cache: 'no-store',
      signal: AbortSignal.any([signal, AbortSignal.timeout(5000)]),
    })
    if (!response.ok) return 'offline'
    const data: unknown = await response.json()
    return data && typeof data === 'object' && 'status' in data && data.status === 'ok'
      ? 'connected'
      : 'offline'
  } catch {
    return 'offline'
  }
}
