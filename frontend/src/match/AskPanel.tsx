import { useEffect, useRef, useState, type FormEvent } from 'react'

const suggestions = ['Who is the top scorer?', 'How many boundaries?', 'Runs in the last over?']
type Props = { token?: string; signIn: () => void; live: boolean; cycle: number; innings: number }
type Reply = { kind: 'answer' | 'error' | 'refusal' | 'unavailable'; text: string }

export function AskPanel({ token, signIn, live, cycle, innings }: Props) {
  const [question, setQuestion] = useState('')
  const [reply, setReply] = useState<Reply>()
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
    setReply(undefined)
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
        setReply({ kind: response.status === 503 ? 'unavailable' : 'error', text })
        return
      }
      const { answer } = await response.json()
      if (typeof answer !== 'string' || !answer.trim()) throw new Error()
      const kind = answer.startsWith('I can only') ? 'refusal' : answer.startsWith('Unavailable') ? 'unavailable' : 'answer'
      setReply({ kind, text: answer })
    } catch {
      if (!controller.signal.aborted) setReply({ kind: 'error', text: 'Could not reach the match. Please retry.' })
    } finally {
      pending.current = null
      if (!controller.signal.aborted) setLoading(false)
    }
  }

  function edit(value: string) {
    setQuestion(value)
    setReply(undefined)
  }

  return <section className="panel ask" aria-label="Ask the Match">
    <div className="fan-heading">
      <h2>Ask the Match</h2><span>Match {cycle} · Innings {innings}</span>
    </div>
    <p id="ask-help">Gemini interprets your question. Answers come from the simulated scorecard.</p>
    {token ? <form aria-busy={loading} onSubmit={ask}>
      <div className="suggestions">
        {suggestions.map(text => <button key={text} type="button" disabled={loading}
          onClick={() => { edit(text); input.current?.focus() }}>{text}</button>)}
      </div>
      <div className="chat-compose">
        <input ref={input} aria-label="Match question" aria-describedby="ask-help" autoComplete="off"
          placeholder="What’s the run rate?" value={question} maxLength={200} readOnly={loading}
          onChange={e => edit(e.target.value)} />
        <button disabled={!question.trim() || !live || loading}>{loading ? 'Asking…' : 'Ask'}</button>
      </div>
    </form> : <button className="join-chat" onClick={signIn}>Sign in to ask</button>}
    <div aria-live="polite">
      {loading && <p className="reply">Checking match records…</p>}
      {!live && token && <p className="reply">Questions paused until the match reconnects.</p>}
      {reply && <p className={'reply ' + reply.kind} role={reply.kind === 'error' ? 'alert' : 'status'}>
        {reply.kind === 'answer' && <b>Match records · </b>}{reply.text}
      </p>}
    </div>
  </section>
}
