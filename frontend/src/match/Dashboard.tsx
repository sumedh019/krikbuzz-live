import { AskPanel } from './AskPanel'
import { ChatPanel } from '../chat/ChatPanel'
import { FanPanels } from '../prediction/FanPanels'
import type { Session } from '../auth/api'
import { Flag } from './Flag'
import { useLiveMatch, type Ball, type Match, type Score } from './live'
import './dashboard.css'

const labels: Record<string, string> = {
  WIDE: 'Wd', NO_BALL: 'Nb', BYE: 'B', LEG_BYE: 'Lb', BOWLED: 'W',
}
const descriptions: Record<string, string> = {
  DOT: 'No run', WIDE: 'Wide', NO_BALL: 'No-ball', BYE: 'One bye', LEG_BYE: 'One leg bye',
  FOUR: 'Four', SIX: 'Six', BOWLED: 'Bowled', SINGLE: '1 run', DOUBLE: '2 runs', TRIPLE: '3 runs',
}

function Chip({ ball }: { ball: Ball }) {
  return <span className={'chip ' + ball.outcome} title={descriptions[ball.outcome]}>
    {labels[ball.outcome] ?? ball.runs}
  </span>
}

function ScorePanel({ match, balls }: { match: Match; balls: Ball[] }) {
  const s = match.scoreboard
  return (
    <section aria-label="Live score" className="score-panel">
      <div className="score-top">
        <span className="team-name"><Flag team={s.battingTeam} />{s.battingTeam}</span>
        <span className="innings">Innings {s.innings} / 2</span>
      </div>
      <div className="score-line" aria-live="polite" aria-atomic="true">
        <strong>{s.runs}/{s.wickets}</strong><span>{s.overs} <small>ov</small></span>
      </div>
      <div className="rates">
        <span>Run rate <b>{s.runRate.toFixed(2)}</b></span>
        <span>Extras <b>{s.extras}</b></span>
        {s.target !== null && <span>Target <b>{s.target}</b></span>}
        {s.requiredRunRate !== null && <span>Required RR <b>{s.requiredRunRate.toFixed(2)}</b></span>}
      </div>
      <p className="situation">
        {s.result ?? (s.inningsComplete ? s.bowlingTeam + ' need ' + (s.runs + 1) + ' to win'
          : s.target !== null ? s.battingTeam + ' need ' + (s.target - s.runs) + ' from ' + (120 - s.legalBalls) + ' balls'
          : s.battingTeam + ' batting first')}
        {s.freeHit && ' · Free hit next'}
      </p>
      <div className="recent"><span>Recent</span>
        {balls.length === 0 ? 'Awaiting first delivery' : balls.slice(-6).map(ball => <Chip key={ball.seq} ball={ball} />)}
      </div>
    </section>
  )
}

function Figures({ score }: { score: Score }) {
  const b = score.bowler
  return (
    <section className="panel figures" aria-label="Current players">
      <table>
        <caption><span className="team-name"><Flag team={score.battingTeam} />Batting</span></caption>
        <thead><tr><th>Batter</th><th>R</th><th>B</th><th>4s</th><th>6s</th><th>SR</th></tr></thead>
        <tbody>
          {[score.striker, score.nonStriker].map(player => player && (
            <tr key={player.id}>
              <th scope="row">{player.name}{player === score.striker && !score.inningsComplete &&
                <span className="strike" title="On strike"> *</span>}</th>
              <td><b>{player.runs}</b></td><td>{player.balls}</td><td>{player.fours}</td><td>{player.sixes}</td>
              <td>{player.balls ? (100 * player.runs / player.balls).toFixed(1) : '—'}</td>
            </tr>
          ))}
        </tbody>
      </table>
      <table>
        <caption><span className="team-name"><Flag team={score.bowlingTeam} />Bowling</span></caption>
        <thead><tr><th>Bowler</th><th>O</th><th>R</th><th>W</th><th>Econ</th></tr></thead>
        <tbody><tr>
          <th scope="row">{b.name}</th><td>{Math.floor(b.legalBalls / 6)}.{b.legalBalls % 6}</td>
          <td>{b.runs}</td><td><b>{b.wickets}</b></td><td>{b.legalBalls ? (6 * b.runs / b.legalBalls).toFixed(2) : '—'}</td>
        </tr></tbody>
      </table>
    </section>
  )
}

function Feed({ balls }: { balls: Ball[] }) {
  return (
    <section className="panel feed">
      <h2>Ball by ball <span>Latest first</span></h2>
      {!balls.length && <p className="message">Waiting for the first ball…</p>}
      <ol aria-label="Ball-by-ball feed" tabIndex={0}>
        {[...balls].reverse().map(ball => (
          <li key={ball.seq}>
            <span className="position">{ball.over - 1}.{ball.ball}</span>
            <Chip ball={ball} />
            <div>
              <p>{ball.bowler} <span>to</span> {ball.batter}</p>
              <p className="call"><b className={ball.commentary?.source === 'AI' ? 'ai' : ''}>
                {ball.commentary?.source === 'AI' ? 'AI' : 'Fallback'}</b>
                {ball.commentary?.text ?? descriptions[ball.outcome]}</p>
              <small>Ball #{ball.seq}{ball.freeHit && ' · Free hit'}
                {ball.commentary?.source !== 'AI' && <> · {ball.scoreboard.runs}/{ball.scoreboard.wickets}</>}
              </small>
            </div>
          </li>
        ))}
      </ol>
    </section>
  )
}

export function Dashboard({ session, signIn }: { session: Session | null; signIn: () => void }) {
  const { match, balls, loading, connection, boardVersion, chat } = useLiveMatch()
  if (loading) return <p className="message" role="status">Connecting to match…</p>
  const error = connection === 'Offline' || connection === 'Reconnecting'
  const warning = error && <p className="notice" role="alert">
    {connection === 'Offline' ? 'Offline. Waiting for your network.' : 'Reconnecting to the match…'}
    {match && ' Showing the last confirmed score.'}
  </p>
  if (!match) return warning || <p className="message">No simulated match available.</p>
  const current = balls.filter(ball => ball.inningsId === match.scoreboard.inningsId)
  return (
    <main className="wrap dashboard">
      <div className="match-header">
        <div>
          <p>Simulated T20 · Match {match.matchCycleId}</p>
          <h1>India <span>vs</span> Australia</h1>
        </div>
        <strong role="status" className={'badge' + (connection !== 'Live' ? ' stale' : '')}>
          {connection}
        </strong>
      </div>
      {warning}
      <div className="board-grid">
        <ScorePanel match={match} balls={current} />
        <AskPanel key={session?.user.id ?? 'anonymous'} token={session?.token} signIn={signIn}
          cycle={match.matchCycleId} innings={match.scoreboard.innings} live={connection === 'Live'} />
        <Feed balls={current} />
        <ChatPanel key={session?.user.id ?? 'viewer'} chat={chat} token={session?.token} live={connection === 'Live'} signIn={signIn} />
        <FanPanels key={session?.user.id ?? 'public'} token={session?.token} signIn={signIn}
          cycle={match.matchCycleId} innings={match.scoreboard.innings}
          live={connection === 'Live'} revision={boardVersion}
          boundary={[match.scoreboard.inningsId, current.at(-1)?.over, match.scoreboard.inningsComplete].join('/')} />
        <Figures score={match.scoreboard} />
      </div>
      <footer>Simulated T20 with fictional squads · Live ball-by-ball feed</footer>
    </main>
  )
}
