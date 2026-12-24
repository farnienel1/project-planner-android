import test from 'node:test'
import assert from 'node:assert/strict'
import { fetchAgain } from './fetch-again.mjs'

const answers = (...list) => {
  const calls = []
  const fetchIt = async (url) => {
    calls.push(url)
    const next = list[Math.min(calls.length, list.length) - 1]
    if (next instanceof Error) throw next
    return { status: next, ok: next >= 200 && next < 300 }
  }
  return { calls, fetchIt, sleep: async () => {} }
}

test('a busy server is asked again until it answers', async () => {
  const s = answers(503, new Error('connection reset'), 429, 200)
  assert.equal((await fetchAgain('u', {}, s)).status, 200)
  assert.equal(s.calls.length, 4)
})

test('a server that stays busy still fails the check', async () => {
  const s = answers(503)
  const res = await fetchAgain('u', {}, s)
  assert.equal(res.ok, false)
  assert.equal(s.calls.length, 5)
})

test('no answer at all is an error after the last try', async () => {
  const s = answers(new Error('no route'))
  await assert.rejects(fetchAgain('u', {}, s), /no route/)
  assert.equal(s.calls.length, 5)
})

test('a file that is not there is not asked for again', async () => {
  const s = answers(404)
  assert.equal((await fetchAgain('u', {}, s)).status, 404)
  assert.equal(s.calls.length, 1)
})

test('a server that never answers is given up on, not waited for', async () => {
  let calls = 0
  const fetchIt = (url, { signal }) => {
    calls++
    return new Promise((_, reject) => signal.addEventListener('abort', () => reject(signal.reason)))
  }
  const alive = setInterval(() => {}, 1000)
  await assert.rejects(fetchAgain('u', {}, { fetchIt, sleep: async () => {}, tryMs: 5, tries: 3 }), { name: 'TimeoutError' })
  clearInterval(alive)
  assert.equal(calls, 3)
})
