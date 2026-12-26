import { useEffect, useRef, useState, type FormEvent } from 'react'

const suggestions = ['Who is the top scorer?', 'Who hit the last six?', 'Wickets last over?']
type Props = { token?: string; signIn: () => void; live: boolean; cycle: number; innings: number }
type Reply = { kind: 'answer' | 'error' | 'refusal' | 'unavailable' | 'clarification'; text: string }

function replyFor(text: string): Reply {
  if (text.startsWith('Please clarify')) return { kind: 'clarification', text }
  if (text.startsWith('I can only')) return { kind: 'refusal', text }
  if (text.startsWith('Unavailable')) return { kind: 'unavailable', text }
  return { kind: 'answer', text }
}

export function AskPanel({ token, signIn, live, cycle, innings }: Props) {
  const [question, setQuestion] = useState('')
  const [replies, setReplies] = useState<Reply[]>([])
  const [loading, setLoading] = useState(false)
  const input = useRef<HTMLInputElement>(null)
  const pending = useRef<AbortController | null>(null)
  useEffect(() => () => pending.current?.abort(), [])

  async function ask(event: FormEvent) {
    event.preventDefault()
    if (!token || !live || pending.current || !question.trim()) return
    const controller = new AbortController()
    pending.current = controller
    setLoading(true)
    setReplies([])
    try {
      const response = await fetch('/api/matches/demo/ask', {
        method: 'POST', headers: { Authorization: 'Bearer ' + token, 'Content-Type': 'application/json' },
        body: JSON.stringify({ question: question.trim() }), credentials: 'omit', redirect: 'error',
        signal: AbortSignal.any([controller.signal, AbortSignal.timeout(20000)]),
      })
      if (!response.ok) {
        const text = response.status === 429 ? 'Please wait three seconds between questions.'
          : response.status === 401 ? 'Session expired. Sign in again.'
          : response.status === 400 ? 'Enter a question of up to 200 characters.'
          : 'Ask the Match is temporarily unavailable. Try again later.'
        setReplies([{ kind: response.status === 503 ? 'unavailable' : 'error', text }])
        return
      }
      const { answer } = await response.json()
      if (typeof answer !== 'string' || !answer.trim()) throw new Error()
      setReplies(answer.split('\n').map(replyFor))
    } catch {
      if (!controller.signal.aborted) setReplies([{ kind: 'error', text: 'Could not reach the match. Please retry.' }])
    } finally {
      pending.current = null
      if (!controller.signal.aborted) setLoading(false)
    }
  }

  function edit(value: string) {
    setQuestion(value)
    setReplies([])
  }

  return <section className="panel ask" aria-label="Ask the Match">
    <div className="fan-heading">
      <h2>Ask the Match</h2><span>Match {cycle} · Innings {innings}</span>
    </div>
    <p id="ask-help">Ask in your own words about a player, team or over. Gemini interprets your question using this simulated match.</p>
    {token ? <form aria-busy={loading} onSubmit={ask}>
      <div className="suggestions">
        {suggestions.map(text => <button key={text} type="button" disabled={loading}
          onClick={() => { edit(text); input.current?.focus() }}>{text}</button>)}
      </div>
      <div className="chat-compose">
        <input ref={input} aria-label="Match question" aria-describedby="ask-help" autoComplete="off"
          placeholder="How many runs in the powerplay?" value={question} maxLength={200} readOnly={loading}
          onChange={e => edit(e.target.value)} />
        <button disabled={!question.trim() || !live || loading}>{loading ? 'Asking…' : 'Ask'}</button>
      </div>
    </form> : <button className="join-chat" onClick={signIn}>Sign in to ask</button>}
    <div aria-live="polite">
      {loading && <p className="reply">Checking match records…</p>}
      {!live && token && <p className="reply">Questions paused until the match reconnects.</p>}
      {replies.map((reply, index) => <p key={index} className={'reply ' + reply.kind} role={reply.kind === 'error' ? 'alert' : 'status'}>
        {reply.kind === 'answer' && <b>Match records · </b>}{reply.text}
      </p>)}
    </div>
  </section>
}
