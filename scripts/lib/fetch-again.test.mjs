import test from 'node:test'
import assert from 'node:assert/strict'
import { apiDoor, fetchAgain } from './fetch-again.mjs'

const answers = (...list) => {
  const calls = []
  const fetchIt = async (url) => {
    calls.push(url)
    const next = list[Math.min(calls.length, list.length) - 1]
    if (next instanceof Error) throw next
    return { status: next, ok: next >= 200 && next < 300 }
  }
  return { calls, fetchIt, sleep: async () => {}, fileServer: { down: false } }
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

const sha = 'a'.repeat(40)
const file = `https://raw.githubusercontent.com/o/r/${sha}/docs/RULEBOOK.md`
const door = `https://api.github.com/repos/o/r/contents/docs/RULEBOOK.md?ref=${sha}`

test('a file server that stays busy: the same file of the same commit is asked for at the API', async () => {
  const s = answers(503, 503, 503, 503, 503, 200)
  const seen = []
  const fetchIt = (url, options) => { seen.push(options.headers); return s.fetchIt(url) }
  const res = await fetchAgain(file, { headers: { Authorization: 'Bearer t', Accept: 'x' } }, { ...s, fetchIt })
  assert.equal(res.status, 200)
  assert.deepEqual(s.calls, [file, file, file, file, file, door])
  assert.deepEqual(seen[5], { Authorization: 'Bearer t', Accept: 'application/vnd.github.raw+json' })
})

test('a file server that says nothing at all: the API is asked too', async () => {
  const s = answers(...Array(5).fill(new Error('no route')), 200)
  assert.equal((await fetchAgain(file, {}, s)).status, 200)
  assert.equal(s.calls[5], door)
})

test('once the file server is given up on, the next file is asked for at the API straight away', async () => {
  const s = answers(503, 503, 503, 503, 503, 200)
  await fetchAgain(file, {}, s)
  assert.equal((await fetchAgain(file, {}, s)).status, 200)
  assert.deepEqual(s.calls.slice(5), [door, door])
})

test('the API busy as well still fails the check', async () => {
  const s = answers(503)
  assert.equal((await fetchAgain(file, {}, s)).ok, false)
  assert.equal(s.calls.length, 10)
})

test('an API that never answers is given up on as well', async () => {
  let calls = 0
  const fetchIt = (url, { signal }) => {
    calls++
    return new Promise((_, reject) => signal.addEventListener('abort', () => reject(signal.reason)))
  }
  const alive = setInterval(() => {}, 1000)
  await assert.rejects(fetchAgain(file, {}, { fetchIt, sleep: async () => {}, tryMs: 5, tries: 2, fileServer: { down: false } }), { name: 'TimeoutError' })
  clearInterval(alive)
  assert.equal(calls, 4)
})

test('a file the file server does not have is not looked for at the API', async () => {
  const s = answers(404)
  assert.equal((await fetchAgain(file, {}, s)).status, 404)
  assert.deepEqual(s.calls, [file])
})

test('only a file of one full commit has a second door', () => {
  assert.equal(apiDoor(file), door)
  assert.equal(apiDoor('https://raw.githubusercontent.com/o/r/main/docs/RULEBOOK.md'), null)
  assert.equal(apiDoor('https://api.github.com/repos/o/r/commits?per_page=1'), null)
})
