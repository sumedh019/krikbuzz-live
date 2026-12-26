import { useCallback, useEffect, useRef, useState } from 'react'

export type ChatMessage = {
  type: 'chat'; matchId: string; id: number; name: string; text: string; timestamp: string
}
type Page = { messages: ChatMessage[]; hasMore: boolean }
const path = '/api/matches/demo/chat'

function valid(message: ChatMessage) {
  return message?.type === 'chat' && message.matchId === 'demo' && Number.isSafeInteger(message.id)
    && message.id > 0 && typeof message.name === 'string' && typeof message.text === 'string'
    && Number.isFinite(Date.parse(message.timestamp))
}

export function useChat(live: boolean) {
  const [messages, setMessages] = useState<ChatMessage[]>([])
  const [status, setStatus] = useState<'loading' | 'ready' | 'error'>('loading')
  const [retry, setRetry] = useState(0)
  const cursor = useRef<number | null>(null)
  const recent = useRef<ChatMessage[]>([])

  // HTTP history, the POST response and a socket echo may arrive in any order.
  const merge = useCallback((incoming: ChatMessage[]) => {
    const indexed = new Map(recent.current.map(item => [item.id, item]))
    for (const message of incoming) {
      if (valid(message)) indexed.set(message.id, message)
    }
    if (cursor.current !== null) {
      while (indexed.has(cursor.current + 1)) cursor.current++
    }
    recent.current = [...indexed.values()].sort((a, b) => a.id - b.id).slice(-100)
    setMessages(recent.current)
  }, [])

  useEffect(() => {
    if (!live) return
    const controller = new AbortController()
    async function sync() {
      setStatus('loading')
      let after = cursor.current
      do {
        const response = await fetch(path + (after === null ? '' : '?after=' + after), {
          cache: 'no-store', signal: AbortSignal.any([controller.signal, AbortSignal.timeout(8000)]),
        })
        if (!response.ok) throw new Error()
        const page: Page = await response.json()
        if (controller.signal.aborted) return
        if (!page.messages.every(valid)) throw new Error()
        const last = page.messages.at(-1)?.id
        if (after === null) cursor.current = last ?? 0
        merge(page.messages)
        // The initial page is the latest window. Only forward recovery follows hasMore.
        if (after === null || !page.hasMore) break
        if (!last || last <= after) throw new Error()
        after = last
      } while (!controller.signal.aborted)
      setStatus('ready')
    }
    void sync().catch(() => {
      if (!controller.signal.aborted) setStatus('error')
    })
    return () => controller.abort()
  }, [live, retry, merge])

  return { messages, status, merge, retry: () => setRetry(n => n + 1) }
}

export async function postMessage(text: string, token: string, signal: AbortSignal): Promise<ChatMessage> {
  const response = await fetch(path, {
    method: 'POST', body: JSON.stringify({ text }),
    headers: { 'Content-Type': 'application/json', Authorization: 'Bearer ' + token },
    signal: AbortSignal.any([signal, AbortSignal.timeout(20000)]), credentials: 'omit', redirect: 'error',
  }).catch(() => { throw new Error('Could not confirm delivery. Check chat before retrying.') })
  if (response.status === 422) throw new Error('Message blocked by moderation. Please rephrase.')
  if (response.status === 429) {
    const seconds = Number(response.headers.get('Retry-After')) || 10
    throw new Error('Five attempts per 10 seconds. Try again in ' + seconds + 's.')
  }
  if (response.status === 503) throw new Error('Moderation is unavailable. Message not sent.')
  if (response.status === 401) throw new Error('Session expired. Sign in again.')
  if (!response.ok) throw new Error('Message not sent. Check your text and try again.')
  const message: ChatMessage = await response.json()
  if (!valid(message)) throw new Error('Could not confirm delivery. Check chat before retrying.')
  return message
}
