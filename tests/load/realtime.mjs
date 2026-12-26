// Node 24, no dependencies. Run on the same host as the application and PostgreSQL.
import assert from 'node:assert/strict'
import { setTimeout as sleep } from 'node:timers/promises'

const origin = new URL(process.argv[2] ?? 'http://127.0.0.1:8080')
const endpoint = new URL('/ws', origin)
endpoint.protocol = origin.protocol === 'https:' ? 'wss:' : 'ws:'
const count = 50
const deliveries = 20
const sessions = new Set()
const errors = []
const notified = new Set()
const chatted = new Set()
const limit = Date.now() + 180000

async function latest() {
  const response = await fetch(new URL('/api/matches', origin), { signal: AbortSignal.timeout(5000) })
  assert.equal(response.status, 200)
  return (await response.json()).find(m => m.id === 'demo').seq
}

async function until(predicate, phase) {
  while (!(await predicate())) {
    assert.equal(errors.length, 0, errors[0])
    assert.ok(Date.now() < limit, 'Timeout in ' + phase)
    await sleep(100)
  }
  assert.equal(errors.length, 0, errors[0])
}

function connect(id, since) {
  const ws = new WebSocket(endpoint + '?matchId=demo&since=' + since)
  const client = { id, ws, cursor: since, received: new Map(), commentary: new Map(), stopping: false }
  sessions.add(client)
  ws.onmessage = event => {
    const now = Date.now()
    try {
      const ball = JSON.parse(event.data)
      if (ball.type === 'commentary') {
        assert.equal(ball.matchId, 'demo')
        assert.ok(Number.isSafeInteger(ball.seq) && ball.seq > 0 && ball.seq <= client.cursor)
        assert.ok(['FALLBACK', 'AI'].includes(ball.source) && ball.text.trim())
        const previous = client.commentary.get(ball.seq)
        if (previous) assert.deepEqual(previous, ball)
        client.commentary.set(ball.seq, ball)
        return
      }
      if (ball.type === 'chat') {
        assert.equal(ball.matchId, 'demo')
        assert.ok(Number.isSafeInteger(ball.id) && ball.id > 0 && !('seq' in ball))
        if (client.chatId) assert.equal(ball.id, client.chatId + 1)
        client.chatId = ball.id
        chatted.add(id)
        return
      }
      if (ball.type === 'leaderboard') {
        assert.equal(ball.matchId, 'demo')
        assert.ok(Number.isSafeInteger(ball.version) && !('seq' in ball))
        notified.add(id)
        return
      }
      assert.equal(ball.type, 'ball')
      assert.equal(ball.matchId, 'demo')
      assert.ok(Number.isSafeInteger(ball.seq))
      assert.equal(ball.seq, client.cursor + 1, 'client ' + id + ' expected ' + (client.cursor + 1) + ', received ' + ball.seq)
      const latency = now - Date.parse(ball.timestamp)
      assert.ok(Number.isFinite(latency) && latency >= 0, 'Invalid timestamp or unsynchronized clocks')
      client.received.set(ball.seq, latency)
      client.cursor = ball.seq
    } catch (error) {
      errors.push(error.message)
    }
  }
  ws.onerror = () => errors.push('WebSocket error for client ' + id)
  ws.onclose = event => {
    if (!client.stopping) errors.push('Unexpected disconnect for client ' + id + ' code ' + event.code)
    sessions.delete(client)
  }
  return client
}

function disconnect(client) {
  client.stopping = true
  client.ws.close()
}

try {
  const initial = await latest()
  const clients = Array.from({ length: count }, (_, i) => connect(i, initial))
  await until(() => clients.every(c => c.ws.readyState === WebSocket.OPEN), 'connections')
  // No connection-establishment replay enters the live latency measurement.
  const start = await latest()
  const end = start + deliveries
  console.log('Measuring', count, 'clients, sequences', start + 1, 'through', end)
  await until(() => clients.every(c => c.cursor >= end), 'live delivery')
  if (process.argv.includes('--expect-commentary')) {
    await until(() => clients.every(c => {
      for (let seq = start + 1; seq <= end; seq++) {
        if (c.commentary.get(seq)?.source !== 'AI') return false
      }
      return true
    }), 'AI commentary for every measured delivery')
    console.log('Clients receiving all commentary lines:', clients.length)
  }
  const times = []
  for (const c of clients) {
    for (let seq = start + 1; seq <= end; seq++) {
      assert.ok(c.received.has(seq), 'Missing delivery ' + seq)
      times.push(c.received.get(seq))
    }
    assert.equal(c.ws.readyState, WebSocket.OPEN)
  }
  times.sort((a, b) => a - b)
  const percentile = p => times[Math.ceil(p * times.length) - 1]
  const late = times.filter(t => t > 1000).length
  console.log(JSON.stringify({ clients: count, deliveries, samples: times.length, p50Ms: percentile(.5),
    p95Ms: percentile(.95), p99Ms: percentile(.99), maxMs: times.at(-1), overOneSecond: late }))

  console.log('Clients notified of leaderboard changes:', notified.size)
  if (process.argv.includes('--expect-leaderboard')) {
    assert.equal(notified.size, count, 'Some clients missed the leaderboard change')
  }
  if (process.argv.includes('--expect-chat')) {
    assert.equal(chatted.size, count, 'Some clients missed live chat')
    console.log('Clients receiving chat:', chatted.size)
  }
  clients.forEach(disconnect)
  await until(() => sessions.size === 0, 'disconnect')
  const before = await latest()
  await until(async () => (await latest()) >= before + 3, 'missed balls')
  const high = await latest()
  const resumed = clients.map(c => connect(c.id, c.cursor))
  await until(() => resumed.every(c => c.ws.readyState === WebSocket.OPEN), 'reconnect')
  const liveAgain = (await latest()) + 1
  await until(() => resumed.every(c => c.cursor >= liveAgain), 'replay and live handoff')
  let replayed = 0
  for (const c of resumed) {
    for (let seq = clients[c.id].cursor + 1; seq <= high; seq++) {
      assert.ok(c.received.has(seq), 'Missed replay sequence ' + seq)
      replayed++
    }
  }
  console.log(JSON.stringify({ reconnected: count, replayed, liveAgain, missing: 0, duplicates: 0 }))
  assert.equal(late, 0, 'Live delivery exceeded one second')
} finally {
  for (const c of sessions) disconnect(c)
}
