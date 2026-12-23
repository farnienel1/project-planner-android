import { writeFileSync } from 'node:fs'
const R = await import('file://' + process.env.WEB + '/lib/canonical/index.ts')
const calls = [], seen = new Set()
const plain = (v) => (v === undefined ? null : JSON.parse(JSON.stringify(v)))
function call(name, ...args) {
  const a = plain(args)
  if (R[name] === undefined) throw new Error('no export ' + name)
  const result = plain(typeof R[name] === 'function' ? R[name](...plain(args)) : R[name])
  const key = name + JSON.stringify(a)
  if (!seen.has(key)) { seen.add(key); calls.push({ function: name, args: a, answer: result }) }
  return result
}
const ORG = 'org1', NOW = 1797861900000, UID = 'u1', JOB = 'j1'
const at = { seconds: 1797000000, nanoseconds: 123456789 }
const doc = (id, voNumber, sequence, status, over = {}) => ({
  id, orgId: ORG, parentType: 'project', parentId: JOB, parentName: 'J-1 · Station Road', origin: 'app', voNumber, sequence, voNumberLocked: status !== 'open', numberHistory: [],
  heading: 'Work ' + id, description: '', status, labour: [], materials: [], customLines: [], subcontractorLines: [], evidence: [], totalLabourHours: 0, materialLineCount: 0, evidenceCount: 0,
  createdByUid: 'u2', createdByName: 'Al', createdAt: at, updatedByUid: 'u2', updatedAt: at, statusHistory: [{ status, byUid: 'u2', byName: 'Al', at }], isDeleted: false, ...over,
})
const docs = {
  v1: doc('v1', 'VO-001', 1, 'submitted', { submittedAt: at }),
  v2: doc('v2', 'VO-002', 2, 'open'),
  v3: doc('v3', 'VO-004', 3, 'open', { numberHistory: [{ from: 'VO-003', to: 'VO-004', at, byUid: 'u2' }] }),
  v4: doc('v4', 'VO-005', 4, 'open', { isDeleted: true }),
}
const item = (d) => ({ ...d, recordType: 'variationItem', organizationId: ORG })
const logOf = (list) => ({ parentId: JOB, parentType: 'project', organizationId: ORG, recordType: 'variationLog', items: list })
const log = logOf([docs.v1, docs.v2])
const tracker = { enabled: true, parentId: JOB, parentType: 'project', prefix: 'VO-', padding: 3, version: 4, lockedByUid: 'u2', lockedByName: 'Al', lockedAt: at }
const KEYS = ['id', 'voNumber', 'status', 'isDeleted', 'voNumberLocked', 'sequence', 'numberHistory', 'statusHistory']
const input = (row) => ({ ...Object.fromEntries(KEYS.map((k) => [k, row[k] ?? null])), submittedAt: row.submittedAtMs ?? null, closedAt: row.closedAtMs ?? null })
const parse = (map) => Object.entries(map).map(([id, d]) => call('parseVariationDocument', id, d))
const numbering = (stored) => { const t = call('parseVariationTrackerDocument', JOB, stored); return { prefix: t.prefix, padding: t.padding, orderLocked: t.orderLocked } }
const STALE = call('VARIATION_RENUMBER_STALE_MESSAGE'), PINNED = call('VARIATION_PINNED_MESSAGE'), GONE = call('VARIATION_NUMBER_CHANGE_NOT_FOUND_MESSAGE')
call('OFFLINE_ONLINE_ONLY_MESSAGE'); call('offlineAvailability', 'variations.renumber')
const dated = (element, steps) => {
  if (!steps.length) return typeof element === 'number' ? { seconds: Math.floor(element / 1000), nanoseconds: (element % 1000) * 1e6 } : element
  const copy = Array.isArray(element) ? [...element] : { ...element }
  if (copy[steps[0]] !== undefined) copy[steps[0]] = dated(copy[steps[0]], steps.slice(1))
  return copy
}
function writeNumbers(writes, items, storedLog, numberChange) {
  for (const w of writes) call('variationCopyDocumentIds', { variationId: w.id, parentId: JOB })
  const copies = writes.map((w) => call('variationRenumberCopyWrites', { variationId: w.id, stored: w.stored, set: w.set, item: items[w.id] ?? null, actorUserId: UID, atMs: NOW, numberChange: numberChange ?? null }))
  let before = null
  for (const c of copies) {
    const sofar = before ? { ...(storedLog ?? {}), ...before.timestampFields.reduce((f, p) => dated(f, p.split('.')), before.fields) } : storedLog
    const next = call('variationLogSave', sofar, c.log, { parentId: JOB, parentType: 'project', organizationId: ORG })
    before = { ...next, fields: { ...(before?.fields ?? {}), ...next.fields } }
  }
  return copies
}
function saveOrder(name, order, { live = docs, base = docs, trackerStored = tracker, items = {}, storedLog = log } = {}) {
  const baseRows = parse(base).map(input)
  call('variationStaleNumberLocks', parse(live).map(input))
  const byId = Object.fromEntries(parse(live).map((r) => [r.id, r]))
  const liveRows = parse(base).map((r) => input(byId[r.id] ?? r))
  if (call('variationRenumberConflict', baseRows, liveRows)) return console.log(name, 'conflict')
  const n = numbering(trackerStored)
  const plan = call('variationRenumberPlan', { rows: liveRows, order, prefix: n.prefix, padding: n.padding, orderLocked: n.orderLocked })
  if (plan.refused) { if (plan.refused !== PINNED) call('variationRenumberFailedMessage', plan.refused); return console.log(name, 'refused', plan.refused) }
  const missing = call('variationRenumberMissingRefusal', plan.changes.map(({ id, from }) => ({ id, from })), Object.keys(live))
  if (missing) return console.log(name, 'missing', missing, call('variationRenumberFailedMessage', missing))
  const writes = plan.changes.map((c) => ({ id: c.id, stored: live[c.id], ans: call('variationRenumberWriteFields', { stored: live[c.id], to: c.to, sequence: c.sequence, at: NOW, byUid: UID }) })).filter((w) => w.ans).map((w) => ({ ...w, set: w.ans.set }))
  const t = call('variationTrackerWriteFields', trackerStored, { kind: 'renumbered' })
  const saved = call('variationRenumberSavedMessage', plan.rows.filter((r) => r.changed).map((r) => ({ from: r.from, to: r.to })), false)
  const copies = writeNumbers(writes, items, storedLog)
  console.log(name, JSON.stringify({ saved, writes: writes.map((w) => [w.id, w.set]), t, items: copies.map((c) => c.item) }))
}
const allItems = { v2: item(docs.v2), v3: item(docs.v3) }
saveOrder('swap', ['v3', 'v2'], { items: allItems })
saveOrder('swap no copies, no log, no tracker', ['v3', 'v2'], { items: {}, storedLog: null, trackerStored: null })
saveOrder('same order', ['v2', 'v3'], { items: allItems })
const changed = { ...docs, v2: { ...docs.v2, status: 'submitted', voNumberLocked: true } }
saveOrder('conflict', ['v3', 'v2'], { live: changed })
saveOrder('locked', ['v3', 'v2'], { trackerStored: { ...tracker, orderLocked: true } })
// v3 is only in a settings copy: on the page, not stored.
const { v3: _gone, ...noV3 } = docs
saveOrder('missing', ['v3', 'v2'], { live: noV3, items: allItems })
// A stale lock on v2.
const locked = { ...docs, v2: { ...docs.v2, voNumberLocked: true } }
saveOrder('stale lock before', ['v3', 'v2'], { live: locked, base: locked, items: allItems })
call('variationStaleNumberLocks', parse({ v2: locked.v2 }).map(input)); call('variationStaleNumberLocks', parse({ v2: docs.v2 }).map(input))
for (const why of ['denied', 'The server did not answer in time.']) call('variationRenumberFailedMessage', why)
saveOrder('after unlock', ['v3', 'v2'], { live: docs, base: locked, items: allItems })
// Reordered previews.
const N = numbering(tracker)
const preview = (order) => call('variationRenumberPlan', { rows: parse(docs).map(input), order, prefix: N.prefix, padding: N.padding, orderLocked: N.orderLocked })
preview([]); 
// Change number.
const admin = { isSuperAdmin: false, isAdmin: true, isManager: false, isOperativeMode: false }
function change(name, id, typed, { confirmed = false, live = docs, trackerStored = tracker, items = allItems, storedLog = log, screenOnly = [] } = {}) {
  const rows = [...parse(live).map(input), ...screenOnly.map(input)]
  const n = numbering(trackerStored)
  const c = call('variationNumberChangeChoice', { typed, variationId: id, variations: rows, tracker: n, role: admin, managesJob: false })
  if (!c.ok || (c.needsConfirm && !confirmed)) return console.log(name, JSON.stringify(c))
  const w = call('variationNumberChangeWriteFields', { stored: live[id], number: c.number, at: NOW, byUid: UID, platform: 'android', variationId: id, variations: rows, tracker: n })
  const t = call('variationNumberChangeTrackerWriteFields', trackerStored, { parentId: JOB, parentType: 'project', actorUid: UID, at: NOW })
  const saved = call('variationRenumberSavedMessage', [{ from: live[id].voNumber, to: c.number }], false)
  const copies = writeNumbers([{ id, stored: live[id], set: w.set }], items, storedLog, { variations: rows, tracker: n })
  console.log(name, JSON.stringify({ saved, w, t, item: copies[0].item }))
}
change('free', 'v2', 'VO-007')
change('digits', 'v2', '9')
change('taken', 'v2', 'VO-001')
change('reuse asked', 'v2', 'VO-003')
change('reuse confirmed', 'v2', 'VO-003', { confirmed: true })
change('no tracker', 'v2', 'VO-007', { trackerStored: null, items: {}, storedLog: null })
change('stale lock', 'v2', 'VO-007', { live: locked })
const only = parse({ v9: doc('v9', 'VO-007', 9, 'open') })
change('screen only', 'v2', 'VO-007', { screenOnly: only })
// Notices.
const roster = [
  { id: 'u1', email: 's@x.test', isActive: true, isAdmin: true, role: 'admin', admin: true, permissionLevel: 'admin' },
  { id: 'u2', email: 'a@x.test', isActive: true, isAdmin: true, role: 'admin', admin: true, permissionLevel: 'admin' },
  { id: 'u3', email: 'm@x.test', isActive: true, isManager: true, role: 'manager', manager: true, permissionLevel: 'manager' },
  { id: 'u4', email: 'n@x.test', isActive: true, isManager: true, role: 'manager', manager: true, permissionLevel: 'manager' },
]
const job = { id: JOB, collection: 'projects', managerIds: ['m3'], managerId: 'm3' }
const managers = [{ id: 'm3', email: 'm@x.test' }, { id: 'm4', email: 'n@x.test' }]
const ids = call('jobManagerUserIds', job, managers, roster)
const me = { displayName: 'Sam Lee', email: 's@x.test' }
const actorName = call('noticePersonName', me)
for (const parentName of ['J-1 · Station Road', null]) console.log(JSON.stringify(call('variationRenumberedNotices', { organizationId: ORG, parentId: JOB, parentName, actorName, roster, jobManagerUserIds: ids, actorUserId: UID })))
for (const c of ['VARIATION_REOPEN_BUTTON_LABEL', 'VARIATION_NUMBER_CHANGE_BUTTON_LABEL', 'VARIATION_NUMBER_REUSE_CONFIRM_BUTTON_LABEL']) console.log(call(c))
console.log(call('variationReopenedMessage', 'VO-001'))
const refs = { docs, locked, changed, noV3, tracker, items: allItems, log, roster, job, managers, only, admin, me }
writeFileSync(process.env.OUT, '{"about":"Made with node from project-planner-web lib/canonical at rulebook 1.146.0 (variations.ts, recordsDocuments.ts, variationSaves.ts). Each call: a function, the exact arguments Android passes, the rulebook’s answer.","refs":' + JSON.stringify(refs) + ',"calls":[\n' + calls.map((c) => JSON.stringify(c)).join(',\n') + '\n]}\n')
console.log(calls.length, 'calls')
