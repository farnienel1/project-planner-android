#!/usr/bin/env node
// Takes the customer legal pack (the terms every person accepts before using the app) from web, word for word.
//
// Web `lib/legal/customerLegalPack.ts` is the source; iOS keeps a hand copy in `CustomerLegalPack.swift`. Android
// doesn't: this script reads the web file (read only), fills in the three values it imports (two rulebook constants
// from the packed script this repo already mirrors, and the processors URL from web `lib/legal/processors.ts`) and
// writes `app/src/main/assets/legal/customer-legal-pack.json` with the web commit it came from.
//
// Usage: node scripts/sync-legal-pack-from-web.mjs [path/to/project-planner-web]   (default ../project-planner-web)
// Never writes into the web folder.

import { readFileSync, writeFileSync, mkdirSync } from 'node:fs'
import { execFileSync } from 'node:child_process'
import { dirname, join, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'
import vm from 'node:vm'

const root = resolve(dirname(fileURLToPath(import.meta.url)), '..')
const web = resolve(process.argv[2] || join(root, '..', 'project-planner-web'))
const packPath = join(web, 'lib/legal/customerLegalPack.ts')
const processorsPath = join(web, 'lib/legal/processors.ts')
const out = join(root, 'app/src/main/assets/legal/customer-legal-pack.json')

// 1. The rulebook constants, from the packed script Android already runs. Run this after a rulebook sync, so the
//    mirrored script and web's text are from the same web commit.
const bundle = readFileSync(join(root, 'core/rulebook/src/main/assets/canonical/canonical-business.js'), 'utf8')
const sandbox = {}
vm.createContext(sandbox)
vm.runInContext(`${bundle}\n;globalThis.__pp = ProjectPlannerCanonical`, sandbox)
const canonical = sandbox.__pp

// 2. The processors URL: web builds it from two string constants.
const processors = readFileSync(processorsPath, 'utf8')
const constant = (name) => {
  const m = processors.match(new RegExp(`export const ${name} = '([^']*)'`))
  if (!m) throw new Error(`${name} not found in lib/legal/processors.ts`)
  return m[1]
}
const values = {
  PROCESSORS_PUBLIC_URL: constant('LEGAL_PUBLIC_ORIGIN') + constant('PROCESSORS_PATH'),
  DELETED_DATA_RETENTION_NOTICE: canonical.DELETED_DATA_RETENTION_NOTICE,
  PERSONAL_SITE_AUDIT_PRIVACY_NOTICE: canonical.PERSONAL_SITE_AUDIT_PRIVACY_NOTICE,
}
for (const [k, v] of Object.entries(values)) if (typeof v !== 'string' || !v) throw new Error(`no value for ${k}`)

// 3. The pack file as plain JavaScript: drop its imports, type declarations and type annotations. The file is data
//    (two constants and one lookup function), so this is all TypeScript it uses; anything else fails loudly below.
let source = readFileSync(packPath, 'utf8')
const imports = [...source.matchAll(/^import \{ (\w+) \} from .*$/gm)].map((m) => m[1])
for (const name of imports) if (!(name in values)) throw new Error(`customerLegalPack.ts now imports ${name}: teach this script its value`)
source = source
  .replace(/^import .*$/gm, '')
  .replace(/^export type \w+ =[^]*?\n(?=\n|export )/gm, '')
  .replace(/^export function [^]*$/m, '')
  .replace(/: LegalDocument\[\]/g, '')
  .replace(/\} as const$/gm, '}')
  .replace(/^export /gm, '')
const context = { ...values }
vm.createContext(context)
vm.runInContext(`${source}\n;globalThis.__out = { LEGAL_ENTITY, LEGAL_PACK_DOCUMENTS }`, context)
const { LEGAL_ENTITY, LEGAL_PACK_DOCUMENTS } = context.__out

const ids = LEGAL_PACK_DOCUMENTS.map((d) => d.id).join(',')
if (ids !== 'saas,dpa,aup,privacy') throw new Error(`unexpected documents: ${ids}`)

let commit = 'unknown'
try {
  commit = execFileSync('git', ['-C', web, 'rev-parse', 'HEAD'], { encoding: 'utf8' }).trim()
} catch {
  // Not a git checkout: the commit stays unknown.
}

const pack = {
  source: `project-planner-web lib/legal/customerLegalPack.ts @ ${commit}`,
  entityName: LEGAL_ENTITY.name,
  tradingName: LEGAL_ENTITY.tradingName,
  version: LEGAL_ENTITY.version,
  effectiveDate: LEGAL_ENTITY.effectiveDate,
  documents: JSON.parse(JSON.stringify(LEGAL_PACK_DOCUMENTS)),
}
mkdirSync(dirname(out), { recursive: true })
writeFileSync(out, JSON.stringify(pack, null, 2) + '\n')
console.log(`Legal pack ${pack.version} (${pack.documents.length} documents) from web ${commit.slice(0, 7)} → ${out}`)
