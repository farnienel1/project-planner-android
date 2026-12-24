#!/usr/bin/env node
// legal-pack-intact: the terms Android shows are the terms web publishes (D7 §1, A5).
//
// app/src/main/assets/legal/customer-legal-pack.json is written only by scripts/sync-legal-pack-from-web.mjs. This
// fetches web `lib/legal/customerLegalPack.ts` and `lib/legal/processors.ts` at web `main`, reruns the same transform
// (scripts/legal-pack-transform.mjs) into memory, and compares the result with the asset byte for byte, ignoring
// only the web commit stamped in its "source" line. It fails when web changed the terms and Android wasn't synced,
// and when the asset was edited by hand. The rule that asks people to accept again is `legalPackNeedsAcceptance`
// (unchanged); iOS keeps its own copy in `CustomerLegalPack.swift`.
//
// Read only: it downloads from GitHub and writes nothing. Uses GITHUB_TOKEN if set (higher API limits).
//   node scripts/check-legal-pack-matches-web.mjs                        web main on GitHub (WEB_BRANCH to change)
//   node scripts/check-legal-pack-matches-web.mjs path/to/project-planner-web   a local web checkout instead

import { execFileSync } from 'node:child_process'
import { readFileSync } from 'node:fs'
import { dirname, join, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'
import { buildLegalPack, SOURCE_PREFIX } from './legal-pack-transform.mjs'
import { fetchAgain } from './lib/fetch-again.mjs'

const ROOT = join(dirname(fileURLToPath(import.meta.url)), '..')
const ASSET = 'app/src/main/assets/legal/customer-legal-pack.json'
const PACK = 'lib/legal/customerLegalPack.ts'
const PROCESSORS = 'lib/legal/processors.ts'

// The web repo sits next to this one under the same GitHub owner: GitHub's own variable in CI, else this checkout's
// origin remote (as scripts/check-mirror-matches-web.mjs).
function owner() {
  if (process.env.GITHUB_REPOSITORY_OWNER) return process.env.GITHUB_REPOSITORY_OWNER
  const url = execFileSync('git', ['-C', ROOT, 'remote', 'get-url', 'origin'], { encoding: 'utf8' }).trim()
  const m = /github\.com[:/]([^/]+)\//.exec(url)
  if (!m) throw new Error(`Can't tell the GitHub owner from the origin remote (${url}).`)
  return m[1]
}

const headers = { Accept: 'application/vnd.github+json' }
if (process.env.GITHUB_TOKEN) headers.Authorization = `Bearer ${process.env.GITHUB_TOKEN}`
async function get(url, text = false) {
  const res = await fetchAgain(url, { headers })
  if (!res.ok) throw new Error(`${res.status} ${res.statusText} for ${url}`)
  return text ? res.text() : res.json()
}

// Web's two files and the commit they were read at.
async function webFiles() {
  const local = process.argv[2]
  if (local) {
    const web = resolve(local)
    return {
      where: `the web checkout ${web}`,
      commit: execFileSync('git', ['-C', web, 'rev-parse', 'HEAD'], { encoding: 'utf8' }).trim(),
      packSource: readFileSync(join(web, PACK), 'utf8'),
      processorsSource: readFileSync(join(web, PROCESSORS), 'utf8'),
    }
  }
  const repo = `${owner()}/project-planner-web`
  const branch = process.env.WEB_BRANCH || 'main'
  // Pin the branch to one commit first, so both files come from the same commit.
  const { sha } = await get(`https://api.github.com/repos/${repo}/commits/${encodeURIComponent(branch)}`)
  const raw = (path) => get(`https://raw.githubusercontent.com/${repo}/${sha}/${path}`, true)
  return { where: `web ${branch}`, commit: sha, packSource: await raw(PACK), processorsSource: await raw(PROCESSORS) }
}

const haveText = readFileSync(join(ROOT, ASSET), 'utf8')
const have = JSON.parse(haveText)
if (typeof have.source !== 'string' || !have.source.startsWith(SOURCE_PREFIX)) {
  console.error(`${ASSET}: its "source" line isn't "${SOURCE_PREFIX}<commit>". The file was edited by hand.`)
  console.error('Run scripts/sync-legal-pack-from-web.mjs in its own PR; never edit this file.')
  process.exit(1)
}

let web
try {
  web = await webFiles()
} catch (error) {
  // Not a drift: web couldn't be read. Say so in one line instead of a stack trace.
  console.error(`Couldn't read web's legal pack (${String(error.message).split('\n')[0]}). Network or access problem, not a terms change: rerun the job.`)
  process.exit(1)
}
// Built with the asset's own stamped commit, so the stamp is the only thing ignored.
const { pack: want, json: wantText } = buildLegalPack({
  packSource: web.packSource,
  processorsSource: web.processorsSource,
  bundleSource: readFileSync(join(ROOT, 'core/rulebook/src/main/assets/canonical/canonical-business.js'), 'utf8'),
  commit: have.source.slice(SOURCE_PREFIX.length),
})

if (wantText !== haveText) {
  console.error(`${ASSET} differs from web's legal pack at ${web.where} (${web.commit.slice(0, 7)}).`)
  for (const key of ['entityName', 'tradingName', 'version', 'effectiveDate']) {
    if (have[key] !== want[key]) console.error(`  ${key}: Android ${JSON.stringify(have[key])}, web ${JSON.stringify(want[key])}`)
  }
  const docs = (p) => new Map((p.documents || []).map((d) => [d.id, JSON.stringify(d)]))
  const [h, w] = [docs(have), docs(want)]
  for (const id of new Set([...h.keys(), ...w.keys()])) {
    if (h.get(id) !== w.get(id)) console.error(`  document "${id}" differs`)
  }
  console.error('Run scripts/sync-legal-pack-from-web.mjs in its own PR (after scripts/sync-rulebook-from-web.sh if the')
  console.error('rulebook is behind too: two of the pack\'s sentences come from the mirrored rulebook). Never edit the file.')
  process.exit(1)
}
console.log(`Legal pack ${have.version} matches ${web.where} (${web.commit.slice(0, 7)}) (the stamped web commit is not compared).`)
