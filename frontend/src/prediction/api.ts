export const buckets = ['0-5', '6-10', '11+'] as const
export type Bucket = typeof buckets[number]
export type Slot = { matchCycleId: number; innings: number; over: number }
export type Pick = Slot & {
  id: string; bucket: Bucket; actualBucket: Bucket | null
  status: 'PENDING' | 'SETTLED' | 'VOID'; points: number
}
export type Predictions = { windows: Slot[]; predictions: Pick[] }
export type Board = {
  version: number
  entries: { rank: number; name: string; points: number; correct: number; settled: number; mine: boolean }[]
}

export async function request<T>(path: 'predictions' | 'leaderboard', token: string | undefined,
                                 signal: AbortSignal, pick?: Slot & { bucket: Bucket }): Promise<T> {
  const response = await fetch('/api/matches/demo/' + path, {
    method: pick ? 'POST' : 'GET',
    headers: {
      ...(token && { Authorization: 'Bearer ' + token }),
      ...(pick && { 'Content-Type': 'application/json' }),
    },
    body: pick && JSON.stringify(pick),
    cache: 'no-store', credentials: 'omit', redirect: 'error',
    signal: AbortSignal.any([signal, AbortSignal.timeout(8000)]),
  }).catch(() => { throw new Error('Connection interrupted. Try again.') })
  if (response.status === 409) throw new Error('Over locked or already submitted. Check the latest options.')
  if (response.status === 401) throw new Error('Session expired. Log out and sign in again.')
  if (!response.ok) throw new Error('Could not ' + (pick ? 'save prediction.' : 'load ' + path + '.'))
  return response.json()
}
