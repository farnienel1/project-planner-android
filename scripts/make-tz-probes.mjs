// Builds the time-zone / ICU probe list, runs it through the SAME packed
// script in Node (V8 + full ICU) as the reference, and writes probes + Node answers for the Android test.
// Run by scripts/sync-rulebook-from-web.sh. Usage: node scripts/make-tz-probes.mjs <canonical-business.js> <out.json>
import fs from 'node:fs'
import vm from 'node:vm'

const [, , bundlePath, outPath] = process.argv
const ctx = vm.createContext({})
vm.runInContext(fs.readFileSync(bundlePath, 'utf8') + '\n;globalThis.ProjectPlannerCanonical = ProjectPlannerCanonical;', ctx)

const zones = [
  'Europe/London', 'Pacific/Auckland', 'Pacific/Chatham', 'Pacific/Kiritimati', 'America/Los_Angeles',
  'America/New_York', 'Asia/Kolkata', 'Australia/Lord_Howe', 'Europe/Dublin', 'UTC',
]
const instants = [
  // Europe/London BST starts 29 Mar 2026 01:00Z, ends 25 Oct 2026 01:00Z
  '2026-03-28T23:30:00Z', '2026-03-29T00:30:00Z', '2026-03-29T00:59:59Z', '2026-03-29T01:00:00Z', '2026-03-29T23:00:00Z',
  '2026-10-24T23:00:00Z', '2026-10-25T00:30:00Z', '2026-10-25T01:00:00Z', '2026-10-25T23:59:59Z',
  // local midnight in London (BST) and Auckland (NZDT +13 / NZST +12)
  '2026-06-30T22:59:59Z', '2026-06-30T23:00:00Z', '2026-12-08T10:59:59Z', '2026-12-08T11:00:00Z',
  // NZ DST ends 5 Apr 2026 (03:00 NZDT -> 02:00 NZST), starts 27 Sep 2026
  '2026-04-04T13:59:59Z', '2026-04-04T14:00:00Z', '2026-09-26T13:59:59Z', '2026-09-26T14:00:00Z',
  // year boundary, leap day
  '2026-12-31T10:59:59Z', '2026-12-31T11:00:00Z', '2028-02-29T12:00:00Z',
]

const probes = []
for (const cc of ['GB', 'NZ', 'US', 'IE', 'IN', 'AU', '', null, 'ZZ']) {
  probes.push({ name: `organizationTimeZone(${cc})`, kind: 'call', fn: 'organizationTimeZone', args: [cc] })
}
for (const zone of zones) {
  for (const iso of instants) {
    probes.push({ name: `dayKey ${zone} ${iso}`, kind: 'call', fn: 'dayKeyInOrganizationZone', args: [iso, zone] })
    probes.push({ name: `lastUpdated ${zone} ${iso}`, kind: 'call', fn: 'offlineLastUpdatedLabel', args: [iso, zone] })
  }
  probes.push({
    name: `raw Intl ${zone}`, kind: 'expr',
    expr: `(${JSON.stringify(instants)}).map(function(i){return new Intl.DateTimeFormat('en-GB',{timeZone:${JSON.stringify(zone)},year:'numeric',month:'2-digit',day:'2-digit',hour:'2-digit',minute:'2-digit',second:'2-digit',hourCycle:'h23',weekday:'short'}).format(new Date(i))})`,
  })
}
// Hand-checked answers (independent of Node): the cases the rulebook's New Zealand / BST rules are about.
const hand = {
  'dayKey Europe/London 2026-03-28T23:30:00Z': '2026-03-28',
  'dayKey Europe/London 2026-03-29T23:00:00Z': '2026-03-30', // 00:00 BST
  'dayKey Europe/London 2026-06-30T22:59:59Z': '2026-06-30',
  'dayKey Europe/London 2026-06-30T23:00:00Z': '2026-07-01',
  'dayKey Europe/London 2026-10-24T23:00:00Z': '2026-10-25', // 00:00 BST, the day the clocks go back
  'dayKey Europe/London 2026-10-25T23:59:59Z': '2026-10-25', // 23:59:59 GMT
  'dayKey Pacific/Auckland 2026-12-08T10:59:59Z': '2026-12-08',
  'dayKey Pacific/Auckland 2026-12-08T11:00:00Z': '2026-12-09',
  'dayKey Pacific/Auckland 2026-04-04T14:00:00Z': '2026-04-05',
  'dayKey Pacific/Kiritimati 2026-12-31T10:59:59Z': '2027-01-01', // UTC+14
  'organizationTimeZone(GB)': 'Europe/London',
  'organizationTimeZone()': 'Europe/London',
  'organizationTimeZone(null)': 'Europe/London',
}
// Sorting with locale options (the script uses localeCompare 76 times)
probes.push({
  name: 'localeCompare base sensitivity', kind: 'expr',
  expr: `['Éclair','eclair','Zoë','zoe','apple','Apple','Ångström','angstrom','Ødegaard','oak'].slice().sort(function(a,b){return a.localeCompare(b,'en',{sensitivity:'base'})||(a<b?-1:a>b?1:0)}).concat([String('a'.localeCompare('A','en',{sensitivity:'base'})),String('é'.localeCompare('e','en-GB',{sensitivity:'base'}))])`,
})
probes.push({ name: 'toLocaleString en-GB number', kind: 'expr', expr: `(1234567.891).toLocaleString('en-GB')` })

const run = (p) => {
  const code = p.kind === 'call'
    ? `JSON.stringify((function(){var f=ProjectPlannerCanonical[${JSON.stringify(p.fn)}];if(typeof f!=='function')return '__missing__';var r=f.apply(null,${JSON.stringify(p.args)});return r===undefined?null:r})())`
    : `JSON.stringify((function(){return ${p.expr}})())`
  return vm.runInContext(code, ctx)
}
for (const p of probes) {
  p.node = run(p)
  if (Object.prototype.hasOwnProperty.call(hand, p.name)) p.expect = JSON.stringify(hand[p.name])
  if (p.expect != null && p.expect !== p.node) {
    console.error(`NODE DISAGREES WITH HAND CHECK: ${p.name}: node=${p.node} expected=${p.expect}`)
    process.exitCode = 1
  }
}
fs.writeFileSync(outPath, JSON.stringify({ nodeVersion: process.version, icu: process.versions.icu, tz: process.versions.tz, probes }, null, 1))
console.log(`${probes.length} probes, ${probes.filter((p) => p.expect).length} hand-checked; node ${process.version} icu ${process.versions.icu} tzdata ${process.versions.tz}`)
