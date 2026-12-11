// The one copy of the legal pack transform: web `lib/legal/customerLegalPack.ts` (and the processors URL from
// `lib/legal/processors.ts`) → the JSON Android ships in `app/src/main/assets/legal/customer-legal-pack.json`.
//
// Used by scripts/sync-legal-pack-from-web.mjs (the only writer of that file) and by
// scripts/check-legal-pack-matches-web.mjs (the read-only CI check), so both always run the same transform.
// Pure: it takes the file texts and returns text; it reads and writes nothing.

import vm from 'node:vm'

/** The line that names the web commit the pack came from; the only line the CI check ignores. */
export const SOURCE_PREFIX = 'project-planner-web lib/legal/customerLegalPack.ts @ '

/**
 * @param {object} input
 * @param {string} input.packSource       web lib/legal/customerLegalPack.ts
 * @param {string} input.processorsSource web lib/legal/processors.ts
 * @param {string} input.bundleSource     the mirrored canonical-business.js (core/rulebook/src/main/assets/canonical)
 * @param {string} input.commit           the web commit, stamped into `source`
 * @returns {{ pack: object, json: string }} the pack and the exact text written to the asset
 */
export function buildLegalPack({ packSource, processorsSource, bundleSource, commit }) {
  // 1. The rulebook constants, from the packed script Android already runs. Sync after a rulebook sync, so the
  //    mirrored script and web's text are from the same web commit.
  const sandbox = {}
  vm.createContext(sandbox)
  vm.runInContext(`${bundleSource}\n;globalThis.__pp = ProjectPlannerCanonical`, sandbox)
  const canonical = sandbox.__pp

  // 2. The processors URL: web builds it from two string constants.
  const constant = (name) => {
    const m = processorsSource.match(new RegExp(`export const ${name} = '([^']*)'`))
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
  let source = packSource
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

  const pack = {
    source: `${SOURCE_PREFIX}${commit}`,
    entityName: LEGAL_ENTITY.name,
    tradingName: LEGAL_ENTITY.tradingName,
    version: LEGAL_ENTITY.version,
    effectiveDate: LEGAL_ENTITY.effectiveDate,
    documents: JSON.parse(JSON.stringify(LEGAL_PACK_DOCUMENTS)),
  }
  return { pack, json: JSON.stringify(pack, null, 2) + '\n' }
}
