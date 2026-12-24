#!/usr/bin/env node
// Downloads web's Firebase emulator config and security rules (firebase.json, firestore.rules, storage.rules,
// firestore.indexes.json) into a folder OUTSIDE this repo, for the firebase-rules CI job. Read only: it never writes
// to web, and nothing it downloads is committed here (Android never keeps its own copy of web's rules, owner answer Q7).
//
// Which web commit: by default the one that published the rulebook pack Android mirrors (the web commit whose
// lib/canonical/dist/canonical-manifest.json has our bundleSha256, found the same way as
// check-mirror-matches-web.mjs). So the rules move only with a "Sync rulebook x.y.z" PR, never under an unrelated PR.
// WEB_REF=<branch or sha> tests against another web commit instead (CI's daily and by-hand runs use main).
//
//   node scripts/fetch-web-firebase-rules.mjs <out-dir>
// Prints the web commit; with GITHUB_OUTPUT set, also writes `commit=<sha>` there. Uses GITHUB_TOKEN if set.

import { execFileSync } from 'node:child_process'
import { appendFileSync, mkdirSync, readFileSync, writeFileSync } from 'node:fs'
import { dirname, join, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'
import { fetchAgain } from './lib/fetch-again.mjs'

const ROOT = join(dirname(fileURLToPath(import.meta.url)), '..')
const out = process.argv[2]
if (!out) {
  console.error('Usage: node scripts/fetch-web-firebase-rules.mjs <out-dir>')
  process.exit(2)
}
if (resolve(out).startsWith(resolve(ROOT) + '/') || resolve(out) === resolve(ROOT)) {
  console.error(`${out} is inside this repo; web's rules are never kept here. Give a folder outside it.`)
  process.exit(2)
}

function owner() {
  if (process.env.GITHUB_REPOSITORY_OWNER) return process.env.GITHUB_REPOSITORY_OWNER
  const url = execFileSync('git', ['-C', ROOT, 'remote', 'get-url', 'origin'], { encoding: 'utf8' }).trim()
  const m = /github\.com[:/]([^/]+)\//.exec(url)
  if (!m) throw new Error(`Can't tell the GitHub owner from the origin remote (${url}).`)
  return m[1]
}
const REPO = `${owner()}/project-planner-web`
const MANIFEST_PATH = 'lib/canonical/dist/canonical-manifest.json'
const FILES = ['firebase.json', 'firestore.rules', 'storage.rules', 'firestore.indexes.json']

const headers = { Accept: 'application/vnd.github+json' }
if (process.env.GITHUB_TOKEN) headers.Authorization = `Bearer ${process.env.GITHUB_TOKEN}`
async function get(url, binary = false) {
  const res = await fetchAgain(url, { headers })
  if (!res.ok) throw new Error(`${res.status} ${res.statusText} for ${url}`)
  return binary ? Buffer.from(await res.arrayBuffer()) : res.json()
}
const raw = (sha, path) => get(`https://raw.githubusercontent.com/${REPO}/${sha}/${path}`, true)

async function packCommit() {
  const ours = JSON.parse(readFileSync(join(ROOT, 'core/rulebook/src/main/assets/canonical/canonical-manifest.json'), 'utf8'))
  for (let page = 1; page <= 3; page++) {
    const commits = await get(`https://api.github.com/repos/${REPO}/commits?path=${MANIFEST_PATH}&per_page=100&page=${page}`)
    if (commits.length === 0) break
    for (const c of commits) {
      const manifest = JSON.parse((await raw(c.sha, MANIFEST_PATH)).toString('utf8'))
      if (manifest.bundleSha256 === ours.bundleSha256) return { sha: c.sha, why: `published rulebook ${ours.rulebookVersion}` }
    }
  }
  throw new Error(`No web commit publishes bundleSha256 ${ours.bundleSha256} (rulebook ${ours.rulebookVersion}); mirror-intact says why.`)
}

async function refCommit(ref) {
  const commit = await get(`https://api.github.com/repos/${REPO}/commits/${encodeURIComponent(ref)}`)
  return { sha: commit.sha, why: `web ${ref}` }
}

const { sha, why } = process.env.WEB_REF ? await refCommit(process.env.WEB_REF) : await packCommit()
mkdirSync(out, { recursive: true })
for (const file of FILES) writeFileSync(join(out, file), await raw(sha, file))
console.log(`Web's Firebase rules at ${sha} (${why}): ${FILES.join(', ')} -> ${out}`)
if (process.env.GITHUB_OUTPUT) appendFileSync(process.env.GITHUB_OUTPUT, `commit=${sha}\n`)
