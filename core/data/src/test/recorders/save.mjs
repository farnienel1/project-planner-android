import { writeFileSync } from 'node:fs'
const R = await import('file://' + process.env.WEB + '/lib/canonical/index.ts')
const calls = []
const seen = new Set()
const plain = (v) => (v === undefined ? null : JSON.parse(JSON.stringify(v)))
function call(name, ...args) {
  const a = plain(args)
  const result = plain(typeof R[name] === 'function' ? R[name](...plain(args)) : R[name])
  const key = name + JSON.stringify(a)
  if (!seen.has(key)) { seen.add(key); calls.push({ function: name, args: a, answer: result }) }
  return result
}
const ORG = 'org1', NOW = 1797861900000, UID = 'u1', NAME = 'Sam Lee'
const ts = (ms, nanos = 0) => ({ seconds: Math.floor(ms / 1000), nanoseconds: nanos || (ms % 1000) * 1e6 })
const actor = { uid: UID, name: NAME }
// The lines as the form builds them.
const labour = call('variationLabourLineFields', { id: 'L1', trade: 'Electrician', operatives: 2, hoursEach: 4 })
const material = call('variationMaterialLineFields', { id: 'M1', name: 'Cable', quantity: '2,5', unit: 'm' })
const custom = call('variationCustomLineFields', { id: 'C1', name: 'Skip', description: 'Eight yard', subcontractorId: '', quoteNumber: '', quantity: '1', cost: '250' })
const sub = call('variationSubcontractorLineFields', { id: 'S1', name: 'Acme', description: '', subcontractorId: 'f1', quoteNumber: 'Q-9', quantity: '2', cost: '99,50' })
// The job's log already holds another variation, with a stored Timestamp.
const other = { id: 'v1', voNumber: 'VO-001', heading: 'Extra socket', status: 'open', createdAt: ts(1797000000123, 123456789), statusHistory: [{ status: 'open', byUid: 'u2', byName: 'Al', at: ts(1797000000123, 123456789) }] }
const log = { parentId: 'j1', parentType: 'project', organizationId: ORG, items: [other] }
const existing = [{ id: 'v1', voNumber: 'VO-001', sequence: 1, numberHistory: [] }]
const newInput = (over) => ({ id: 'NEW-1', organizationId: ORG, parentType: 'project', parentId: 'j1', parentName: 'J-1 · Station Road', origin: 'app', voNumber: 'VO-002', heading: 'Extra lighting', description: 'Asked for by the client.', labour: [labour], materials: [material], customLines: [custom], subcontractorLines: [sub], existing, tracker: { prefix: 'VO-', padding: 3 }, actor, nowMs: NOW, ...over })
const ctx = (parentType = 'project', parentId = 'j1') => ({ parentId, parentType, organizationId: ORG })
function add(over, storedLog) {
  const input = newInput(over)
  const made = call('newVariationRow', input)
  if (!made.row) return made
  const fields = call('variationFields', made.row)
  const entry = call('variationLogEntryFields', null, made.row)
  call('variationItemCopyFields', made.row, ORG)
  call('variationCopyDocumentIds', { variationId: input.id, parentId: input.parentId })
  call('variationLogSave', storedLog, entry, ctx(input.parentType, input.parentId))
  return made.row
}
const added = add({}, log)
add({}, null)
add({ voNumber: 'VO-001' }, log)
const small = add({ parentType: 'smallWork', labour: [], materials: [], customLines: [], subcontractorLines: [] }, null)

// An edit of a stored variation: an old labour line without crew, a stored file, and dates to the nanosecond.
const stored = {
  id: 'v1', orgId: ORG, parentType: 'project', parentId: 'j1', parentName: 'J-1 · Station Road', origin: 'app', voNumber: 'VO-001', sequence: 1, voNumberLocked: false, numberHistory: [],
  heading: 'Extra socket', description: 'By the door.', status: 'open',
  labour: [{ id: 'L0', trade: 'Plasterer', hours: 3 }], materials: [{ id: 'M0', name: 'Box', quantity: '1-' }], customLines: [], subcontractorLines: [],
  evidence: [{ id: 'E1', fileName: 'wall.jpg', contentType: 'image/jpeg', storagePath: 'organizations/org1/variations/v1/wall.jpg', downloadURL: 'https://x.test/wall.jpg', uploadedByUid: 'u2', uploadedAt: ts(1797000000123, 123456789) }],
  totalLabourHours: 3, materialLineCount: 1, evidenceCount: 1, createdByUid: 'u2', createdByName: 'Al', createdAt: ts(1797000000123, 123456789), updatedByUid: 'u2', updatedAt: ts(1797000000123, 123456789),
  statusHistory: [{ status: 'open', byUid: 'u2', byName: 'Al', at: ts(1797000000123, 123456789) }], isDeleted: false,
}
const opened = call('variationSaveRow', 'v1', stored, { nowMs: NOW })
const base = call('variationRowWithCounters', opened)
function persist(b, next, write, storedLog, storedDoc = stored) {
  const entry = call('variationLogEntryFields', b, next)
  call('variationLogSave', storedLog, entry, ctx())
  // No item copy yet: the whole variation as it is after the change.
  const merged = { ...storedDoc, ...write.set }
  for (const key of write.remove) delete merged[key]
  const now = call('variationSaveRow', 'v1', merged, { nowMs: NOW })
  call('variationFields', now)
  call('variationItemCopyFields', now, ORG)
}
function edit(over) {
  const form = { heading: opened.heading, description: opened.description, labour: opened.labour, materials: opened.materials, customLines: opened.customLines, subcontractorLines: opened.subcontractorLines, ...over }
  const same = call('variationRowWithCounters', { ...opened, ...form })
  const probe = call('variationEditFields', base, same)
  if (!Object.keys(probe.set).length && !probe.remove.length) return null
  const next = { ...same, updatedByUid: UID, updatedAtMs: NOW }
  const write = call('variationEditFields', base, next)
  persist(base, next, write, log)
  return write
}
call('variationCopyDocumentIds', { variationId: 'v1', parentId: 'j1' })
console.log('unchanged', edit({}))
console.log('heading', JSON.stringify(edit({ heading: 'Extra double socket' })))
console.log('line', JSON.stringify(edit({ labour: [...opened.labour, labour] })))
function status(storedDoc, to) {
  const row = call('variationSaveRow', 'v1', storedDoc, { nowMs: NOW })
  if (row.status === to) return null
  const change = { status: to, actor, nowMs: NOW }
  const next = call('variationRowWithStatus', row, change)
  const write = call('variationStatusChangeFields', row, change)
  persist(row, next, write, log, storedDoc)
  return write
}
const s = status(stored, 'submitted'); console.log('submitted', JSON.stringify(s))
console.log('same', status(stored, 'open'))
const sent = { ...stored, status: 'submitted', voNumberLocked: true, submittedAt: ts(1797000000123, 123456789), statusHistory: [...stored.statusHistory, { status: 'submitted', byUid: 'u2', byName: 'Al', at: ts(1797000000123, 123456789) }] }
console.log('reopened', JSON.stringify(status(sent, 'open')))
// Save pressed again after a lost reply: the variation is stored already.
const whole = call('variationFields', added)
const savedNew = structuredClone(whole.fields)
for (const path of whole.timestampFields) {
  const keys = path.split('.'); const last = keys.pop()
  const at = keys.reduce((o, k) => o[k], savedNew)
  if (typeof at[last] === 'number') at[last] = ts(at[last])
}
function again(heading) {
  add({ heading }, log)
  const openedNew = call('variationSaveRow', 'NEW-1', savedNew, { nowMs: NOW })
  const b = call('variationRowWithCounters', openedNew)
  const same = call('variationRowWithCounters', { ...openedNew, heading, description: 'Asked for by the client.', labour: [labour], materials: [material], customLines: [custom], subcontractorLines: [sub] })
  const probe = call('variationEditFields', b, same)
  if (!Object.keys(probe.set).length && !probe.remove.length) return null
  const next = { ...same, updatedByUid: UID, updatedAtMs: NOW }
  const write = call('variationEditFields', b, next)
  call('variationLogSave', log, call('variationLogEntryFields', b, next), ctx())
  return write
}
console.log('again, the same', again('Extra lighting'))
console.log('again, retitled', JSON.stringify(again('Extra lighting, hall')), JSON.stringify(savedNew))
// Constants and the saved trades.
for (const c of ['EDIT_OF_MISSING_DOCUMENT_MESSAGE', 'VARIATION_TRADES_DOCUMENT_ID', 'OFFLINE_ONLINE_ONLY_MESSAGE']) call(c)
call('parseVariationTrades', { customTrades: ['Roofer', 'roofer', 'Glazier'] }); call('parseVariationTrades', null)
call('offlineAvailability', 'variations.save')
// Notices.
const roster = [
  { id: 'u1', email: 's@x.test', isActive: true, isAdmin: true, role: 'admin', admin: true, permissionLevel: 'admin' },
  { id: 'u2', email: 'a@x.test', isActive: true, isAdmin: true, role: 'admin', admin: true, permissionLevel: 'admin' },
  { id: 'u3', email: 'm@x.test', isActive: true, isManager: true, role: 'manager', manager: true, permissionLevel: 'manager' },
  { id: 'u4', email: 'n@x.test', isActive: true, isManager: true, role: 'manager', manager: true, permissionLevel: 'manager' },
  { id: 'u5', email: 'o@x.test', isActive: true, role: 'operative', permissionLevel: 'operative' },
]
const job = { id: 'j1', collection: 'projects', managerIds: ['m3'], managerId: 'm3' }
const managers = [{ id: 'm3', email: 'm@x.test' }, { id: 'm4', email: 'n@x.test' }]
const ids = call('jobManagerUserIds', job, managers, roster)
const named = (row) => ({ id: row.id, voNumber: row.voNumber, origin: row.origin, parentName: row.parentName, parentType: row.parentType })
console.log('notices', ids, JSON.stringify(call('variationAddedNotices', { roster, jobManagerUserIds: ids, actorUserId: UID, organizationId: ORG, variation: named(added) }), null, 1))
call('variationAddedNotices', { roster, jobManagerUserIds: [], actorUserId: UID, organizationId: ORG, variation: named(small) })
call('jobManagerUserIds', job, [], roster)
const refs = { log, stored, sent, roster, job, managers, labour, material, custom, sub, added, small, savedNew }
writeFileSync(process.env.OUT, '{"about":"Made with node from project-planner-web lib/canonical at rulebook 1.146.0 (variationSaves.ts and what it calls). Each call: a function, the exact arguments Android passes, the rulebook’s answer.","refs":' + JSON.stringify(refs) + ',"calls":[\n' + calls.map((c) => JSON.stringify(c)).join(',\n') + '\n]}\n')
console.log(calls.length, 'calls')
