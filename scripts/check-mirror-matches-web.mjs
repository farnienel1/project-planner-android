#!/usr/bin/env node
// mirror-intact, part 2: the mirror is byte for byte what web published.
//
// scripts/check-rulebook-mirror.sh only proves the mirror agrees with itself, so a hand edit that is re-hashed into
// the .sha256 file and the manifest would pass it. This finds the web commit whose published manifest has the same
// bundleSha256 as ours, then compares all seven mirrored files with that commit, byte for byte. It also rebuilds the
// time-zone probe list and checks every probe and every hand-checked answer (only Node's own answers may differ,
// because they come from the local Node's ICU).
//
// Read only: it downloads from GitHub and writes nothing. Uses GITHUB_TOKEN if set (higher API limits).
//   node scripts/check-mirror-matches-web.mjs

import { execFileSync } from 'node:child_process'
import { mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { dirname, join } from 'node:path'
import { fileURLToPath } from 'node:url'
import { fetchAgain } from './lib/fetch-again.mjs'

const ROOT = join(dirname(fileURLToPath(import.meta.url)), '..')
// The web repo sits next to this one under the same GitHub owner: GitHub's own variable in CI, else this checkout's
// origin remote.
function owner() {
  if (process.env.GITHUB_REPOSITORY_OWNER) return process.env.GITHUB_REPOSITORY_OWNER
  const url = execFileSync('git', ['-C', ROOT, 'remote', 'get-url', 'origin'], { encoding: 'utf8' }).trim()
  const m = /github\.com[:/]([^/]+)\//.exec(url)
  if (!m) throw new Error(`Can't tell the GitHub owner from the origin remote (${url}).`)
  return m[1]
}
const REPO = `${owner()}/project-planner-web`
const A = 'core/rulebook/src/main/assets/canonical'
const T = 'core/rulebook/src/androidTest/assets'
const FILES = [
  ['lib/canonical/dist/canonical-business.js', `${A}/canonical-business.js`],
  ['lib/canonical/dist/canonical-business.sha256', `${A}/canonical-business.js.sha256`],
  ['lib/canonical/dist/canonical-manifest.json', `${A}/canonical-manifest.json`],
  ['docs/RULEBOOK.md', 'docs/RULEBOOK.md'],
  ['lib/canonical/parity-fixture.json', `${T}/CanonicalParityFixture.json`],
  ['lib/canonical/cross-platform-contract.json', `${T}/CrossPlatformContract.json`],
  ['lib/canonical/data-parity-fixture.json', `${T}/DataParityFixture.json`],
]
const MANIFEST_PATH = 'lib/canonical/dist/canonical-manifest.json'

const headers = { Accept: 'application/vnd.github+json' }
if (process.env.GITHUB_TOKEN) headers.Authorization = `Bearer ${process.env.GITHUB_TOKEN}`

async function get(url, binary = false) {
  const res = await fetchAgain(url, { headers })
  if (!res.ok) throw new Error(`${res.status} ${res.statusText} for ${url}`)
  return binary ? Buffer.from(await res.arrayBuffer()) : res.json()
}
const raw = (sha, path) => get(`https://raw.githubusercontent.com/${REPO}/${sha}/${path}`, true)

const ours = JSON.parse(readFileSync(join(ROOT, `${A}/canonical-manifest.json`), 'utf8'))

// The web commits that changed the published manifest, newest first; find the one that published our pack.
let source = null
for (let page = 1; page <= 3 && !source; page++) {
  const commits = await get(`https://api.github.com/repos/${REPO}/commits?path=${MANIFEST_PATH}&per_page=100&page=${page}`)
  if (commits.length === 0) break
  for (const c of commits) {
    const manifest = JSON.parse((await raw(c.sha, MANIFEST_PATH)).toString('utf8'))
    if (manifest.bundleSha256 === ours.bundleSha256) {
      source = c.sha
      break
    }
  }
}
if (!source) {
  console.error(`No web commit publishes bundleSha256 ${ours.bundleSha256} (rulebook ${ours.rulebookVersion}).`)
  console.error('The mirror was edited by hand, or taken from an unmerged web branch. Run scripts/sync-rulebook-from-web.sh --github.')
  process.exit(1)
}

let failed = false
for (const [webPath, androidPath] of FILES) {
  const want = await raw(source, webPath)
  const have = readFileSync(join(ROOT, androidPath))
  if (!want.equals(have)) {
    console.error(`${androidPath} differs from web ${webPath} at ${source.slice(0, 7)}.`)
    failed = true
  }
}

// Time-zone probes: rebuild from the mirrored script and compare everything except Node's own answers.
const dir = mkdtempSync(join(tmpdir(), 'tzprobes-'))
try {
  const out = join(dir, 'probes.json')
  execFileSync(process.execPath, [join(ROOT, 'scripts/make-tz-probes.mjs'), join(ROOT, `${A}/canonical-business.js`), out], {
    stdio: ['ignore', 'ignore', 'inherit'],
  })
  const strip = (file) => JSON.parse(readFileSync(file, 'utf8')).probes.map(({ node, ...rest }) => rest)
  const fresh = JSON.stringify(strip(out))
  const mirrored = JSON.stringify(strip(join(ROOT, `${T}/TimeZoneProbes.json`)))
  if (fresh !== mirrored) {
    console.error(`${T}/TimeZoneProbes.json: its probes or hand-checked answers differ from scripts/make-tz-probes.mjs.`)
    failed = true
  }
} finally {
  rmSync(dir, { recursive: true, force: true })
}

if (failed) {
  console.error('The rulebook mirror was changed by hand. Run scripts/sync-rulebook-from-web.sh --github; never edit these files.')
  process.exit(1)
}
console.log(`Mirror matches web ${source.slice(0, 7)} byte for byte (rulebook ${ours.rulebookVersion}); time-zone probes match.`)
writeFileSync // (keeps the import list honest for readers: this script writes nothing in the repo)
