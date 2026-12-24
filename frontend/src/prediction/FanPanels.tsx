import { useEffect, useRef, useState } from 'react'
import { buckets, request, type Board, type Bucket, type Pick, type Predictions, type Slot } from './api'
import './predictions.css'

function key(slot: Slot) {
  return [slot.matchCycleId, slot.innings, slot.over].join('/')
}

function label(slot: Slot) {
  return 'Match ' + slot.matchCycleId + ' · Innings ' + slot.innings + ' · Over ' + slot.over
}

function useSnapshot<T>(path: 'predictions' | 'leaderboard', token: string | undefined,
                        live: boolean, trigger: string) {
  const [data, setData] = useState<T>()
  const [error, setError] = useState('')
  const [revision, setRevision] = useState(0)
  useEffect(() => {
    if (!live) return
    const controller = new AbortController()
    const { signal } = controller
    setError('')
    request<T>(path, token, signal).then(result => {
      if (!signal.aborted) setData(result)
    }).catch(reason => {
      if (!signal.aborted) setError(reason.message)
    })
    return () => controller.abort()
  }, [path, token, live, trigger, revision])
  const retry = () => setRevision(value => value + 1)
  const feedback = error
    ? <p role="alert">{error} <button className="retry" onClick={retry}>Retry</button></p>
    : !data && <p>{live ? 'Loading…' : 'Waiting for live connection…'}</p>
  return { data, feedback, retry }
}

type Props = {
  token?: string
  live: boolean
  revision: number
  boundary: string
  cycle: number
  innings: number
  signIn: () => void
}

function Leaderboard({ live, token, revision }: Props) {
  const { data, feedback } = useSnapshot<Board>('leaderboard', token, live, String(revision))
  const mine = data?.entries.find(entry => entry.mine)
  return (
    <section className="panel standings" aria-label="Leaderboard">
      <div className="fan-heading"><h2>Leaderboard</h2><span>All matches</span></div>
      {feedback}
      {token && data && <p className="my-rank" aria-live="polite">
        {mine ? 'Your rank #' + mine.rank + ' · ' + mine.points + ' pts' : 'Unranked · 0 pts'}
      </p>}
      {data && (data.entries.length === 0
        ? <p className="empty-ranks">The first settled predictions will appear here.</p>
        : <div className="rank-list" tabIndex={0} aria-label="Fan rankings">
          <table>
            <thead><tr><th>#</th><th>Fan</th><th>Settled</th><th>Correct</th><th>Pts</th></tr></thead>
            <tbody>{data.entries.map(entry => (
              <tr key={entry.rank} className={entry.mine ? 'mine' : ''}>
                <td>{entry.rank}</td><th scope="row">{entry.name}{entry.mine && ' (you)'}</th>
                <td>{entry.settled}</td><td>{entry.correct}</td><td><b>{entry.points}</b></td>
              </tr>
            ))}</tbody>
          </table>
        </div>)}
    </section>
  )
}

function History({ data }: { data: Predictions }) {
  const previous = data.predictions.filter(p => !data.windows.some(w => key(w) === key(p)))
  if (!previous.length) return null
  return <div className="pick-history" aria-live="polite" tabIndex={0}>
    {previous.map(p => <div key={p.id}>
      <span>{label(p)} · Pick {p.bucket}</span>
      <b>{p.status === 'PENDING' ? 'Locked' : p.status === 'VOID' ? 'Void · 0 pts'
        : 'Settled · ' + p.actualBucket + ' · +' + p.points + ' pts'}</b>
    </div>)}
  </div>
}

function PredictionPanel({ token, live, revision, boundary, cycle, innings, signIn }: Props) {
  const { data, feedback, retry } = useSnapshot<Predictions>('predictions', token, live, boundary + '/' + revision)
  const [target, setTarget] = useState('')
  const [choice, setChoice] = useState<{ slot: string; bucket: Bucket }>()
  const [sending, setSending] = useState(false)
  const [message, setMessage] = useState('')
  const submission = useRef<AbortController | null>(null)
  useEffect(() => () => submission.current?.abort(), [])

  const slot = data?.windows.find(w => key(w) === target) ?? data?.windows[0]
  const saved = slot && data?.predictions.find(p => key(p) === key(slot))
  const selected = slot && choice?.slot === key(slot) ? choice.bucket : undefined

  async function submit() {
    if (!live || !slot || !selected || !token || saved || sending) return
    const controller = new AbortController()
    submission.current = controller
    setMessage('')
    setSending(true)
    try {
      await request<Pick>('predictions', token, controller.signal, { ...slot, bucket: selected })
      if (!controller.signal.aborted) setChoice(undefined)
    } catch (error) {
      if (!controller.signal.aborted) setMessage(error instanceof Error ? error.message : 'Please try again.')
    } finally {
      if (!controller.signal.aborted) {
        setSending(false)
        retry()
      }
    }
  }

  return (
    <section className="panel predictions" aria-label="Over predictions">
      <div className="fan-heading">
        <h2>Predict the over</h2>
        {slot && <span>{saved ? 'Submitted' : live ? 'Open' : 'Paused'}</span>}
      </div>
      {feedback}
      {slot && data && <>
        <label className="slot-select">
          <span className="sr-only">Prediction window</span>
          <select value={key(slot)} disabled={sending} onChange={event => {
            setTarget(event.target.value)
            setChoice(undefined)
            setMessage('')
          }}>
            {data.windows.map(w => <option key={key(w)} value={key(w)}>
              {w.matchCycleId !== cycle ? 'Next match' : w.innings !== innings ? 'Next innings' : 'Next over'}
              {' · ' + label(w)}
            </option>)}
          </select>
        </label>
        <fieldset disabled={!token || !live || !!saved || sending}>
          <legend>How many runs, including extras?</legend>
          <div className="buckets">{buckets.map(bucket => (
            <label key={bucket}>
              <input type="radio" name="bucket" value={bucket} checked={(saved?.bucket ?? selected) === bucket}
                onChange={() => setChoice({ slot: key(slot), bucket })} />
              <span>{bucket}</span>
            </label>
          ))}</div>
        </fieldset>
        <div className="pick-action">
          <p>Exact +10 · Adjacent +3<br />Locks on the first attempt.</p>
          {!token ? <button onClick={signIn}>Sign in to predict</button>
            : saved ? <strong>Submitted · {saved.bucket}</strong>
            : <button disabled={!live || !selected || sending} onClick={submit}>
              {sending ? 'Submitting…' : 'Submit prediction'}
            </button>}
        </div>
      </>}
      {message && <p role="alert">{message}</p>}
      {data && <History data={data} />}
    </section>
  )
}

export function FanPanels(props: Props) {
  return <>
    <PredictionPanel {...props} />
    <Leaderboard {...props} />
  </>
}
