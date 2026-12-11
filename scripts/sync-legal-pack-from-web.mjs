#!/usr/bin/env node
// Takes the customer legal pack (the terms every person accepts before using the app) from web, word for word.
//
// Web `lib/legal/customerLegalPack.ts` is the source; iOS keeps a hand copy in `CustomerLegalPack.swift`. Android
// doesn't: this script reads the web file (read only), fills in the three values it imports (two rulebook constants
// from the packed script this repo already mirrors, and the processors URL from web `lib/legal/processors.ts`) and
// writes `app/src/main/assets/legal/customer-legal-pack.json` with the web commit it came from. The transform itself
// is scripts/legal-pack-transform.mjs, shared with the CI check scripts/check-legal-pack-matches-web.mjs.
//
// Usage: node scripts/sync-legal-pack-from-web.mjs [path/to/project-planner-web]   (default ../project-planner-web)
// Never writes into the web folder.

import { readFileSync, writeFileSync, mkdirSync } from 'node:fs'
import { execFileSync } from 'node:child_process'
import { dirname, join, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'
import { buildLegalPack } from './legal-pack-transform.mjs'

const root = resolve(dirname(fileURLToPath(import.meta.url)), '..')
const web = resolve(process.argv[2] || join(root, '..', 'project-planner-web'))
const out = join(root, 'app/src/main/assets/legal/customer-legal-pack.json')

let commit = 'unknown'
try {
  commit = execFileSync('git', ['-C', web, 'rev-parse', 'HEAD'], { encoding: 'utf8' }).trim()
} catch {
  // Not a git checkout: the commit stays unknown.
}

const { pack, json } = buildLegalPack({
  packSource: readFileSync(join(web, 'lib/legal/customerLegalPack.ts'), 'utf8'),
  processorsSource: readFileSync(join(web, 'lib/legal/processors.ts'), 'utf8'),
  bundleSource: readFileSync(join(root, 'core/rulebook/src/main/assets/canonical/canonical-business.js'), 'utf8'),
  commit,
})
mkdirSync(dirname(out), { recursive: true })
writeFileSync(out, json)
console.log(`Legal pack ${pack.version} (${pack.documents.length} documents) from web ${commit.slice(0, 7)} → ${out}`)
