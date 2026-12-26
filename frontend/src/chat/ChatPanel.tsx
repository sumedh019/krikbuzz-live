import { useEffect, useRef, useState, type FormEvent } from 'react'
import { postMessage, type ChatMessage, type useChat } from './useChat'
import './chat.css'

const time = new Intl.DateTimeFormat(undefined, { hour: '2-digit', minute: '2-digit' })

function Composer({ token, live, merge }: {
  token: string; live: boolean; merge: (messages: ChatMessage[]) => void
}) {
  const [text, setText] = useState('')
  const [error, setError] = useState('')
  const [sending, setSending] = useState(false)
  const pending = useRef<AbortController | null>(null)
  const input = useRef<HTMLInputElement>(null)
  useEffect(() => () => pending.current?.abort(), [])

  async function send(event: FormEvent) {
    event.preventDefault()
    if (!live || pending.current || !text.trim()) return
    const controller = new AbortController()
    pending.current = controller
    setError('')
    setSending(true)
    try {
      const message = await postMessage(text.trim(), token, controller.signal)
      if (!controller.signal.aborted) {
        merge([message])
        setText('')
      }
    } catch (cause) {
      if (!controller.signal.aborted) setError(cause instanceof Error ? cause.message : 'Message not sent.')
    } finally {
      pending.current = null
      if (!controller.signal.aborted) {
        setSending(false)
        input.current?.focus()
      }
    }
  }

  return <form onSubmit={send} aria-busy={sending}>
    <div className="chat-compose">
      <input aria-label="Chat message" placeholder={live ? 'Join the conversation…' : 'Reconnecting…'}
        aria-describedby="chat-help" autoComplete="off" maxLength={500} ref={input}
        value={text} onChange={event => setText(event.target.value)} readOnly={sending} disabled={!live} />
      <button disabled={!live || !text.trim() || sending}>{sending ? 'Sending…' : 'Send'}</button>
    </div>
    <small id="chat-help">Public · Checked by Gemini before posting · {text.length}/500</small>
    {error && <p role="alert">{error}</p>}
  </form>
}

type Props = { chat: ReturnType<typeof useChat>; token?: string; live: boolean; signIn: () => void }

export function ChatPanel({ chat, token, live, signIn }: Props) {
  const log = useRef<HTMLDivElement>(null)
  const follow = useRef(true)
  useEffect(() => {
    if (log.current && follow.current) log.current.scrollTop = log.current.scrollHeight
  }, [chat.messages])

  return <section className="panel chat" aria-label="Fan chat">
    <div className="fan-heading">
      <h2>Fan chat</h2><span>{live ? 'Moderated' : 'Paused'}</span>
    </div>
    <div className="chat-log" role="log" aria-label="Match messages" tabIndex={0} ref={log}
      onScroll={({ currentTarget: el }) => {
        follow.current = el.scrollHeight - el.scrollTop - el.clientHeight < 32
      }}>
      {chat.status === 'loading' && !chat.messages.length && <p>Loading chat…</p>}
      {chat.status === 'ready' && !chat.messages.length && <p>No messages yet. Start the conversation.</p>}
      {chat.messages.map(message => (
        <article key={message.id}>
          <header><b dir="auto">{message.name}</b>
            <time dateTime={message.timestamp}>{time.format(new Date(message.timestamp))}</time>
          </header>
          <p dir="auto">{message.text}</p>
        </article>
      ))}
    </div>
    {chat.status === 'error' && <p role="alert">Could not load chat. <button className="retry" onClick={chat.retry}>Retry</button></p>}
    {token ? <Composer token={token} live={live} merge={chat.merge} />
      : <button className="join-chat" onClick={signIn}>Sign in to chat</button>}
  </section>
}
