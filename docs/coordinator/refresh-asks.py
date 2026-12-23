"""Moves the web requests that 1.144.0-1.146.0 shipped out of the open list. Run from a checkout of the Android repo."""
import re
p='docs/reports/WEB_ASKS_FOR_LAUNCH.md'; t=open(p,encoding='utf-8').read()
SHIPPED={
 'P20':('1.144.0','Leave lists: Upcoming, Requests, Team, report (`leaveRowsForPerson`, `teamLeaveSoon`, `leaveAlsoOff`, `annualLeaveTeamFilter`)','A61, A62, A63, A64'),
 'P32':('1.144.0','A job\'s Active users and who may open it (`jobActiveUsers`, `canViewJobActiveUsers`)','A39, A41'),
 'P74':('1.144.0','Edit booking\'s slots (`editSlotChoices`, `editSlotSave`)','A32'),
 'P75':('1.144.0','A firm booking\'s people (`resolveSubcontractorBookingPeople`, `parseBookedPeopleFields`)','A33'),
 'P218':('1.144.0','Writing a firm booking\'s people (`subcontractorBookingPeopleWriteFields`)','A33'),
 'P214':('1.146.0','Book labour\'s list of people (`bookLabourCandidates`, `bookLabourUserForRow`)','A28'),
 'P216':('1.146.0','Book labour\'s role chips (`personRoleChips`)','A28'),
 'P215':('1.146.0','One person\'s start time after existing bookings (`bookLabourOperativeDraft`; web does not call it, an owner question on web)','A28'),
 'P72':('1.146.0','The overtime reopen notice (`overtimeReopenedNotifications`)','A32, A34, A81'),
 'P132':('1.146.0','Variations: save, items, log, status ((a), (b) and (e) only)','A52'),
 'P133':('1.146.0','Variations: renumber and copies','A52'),
 'P247':('1.146.0','Variations addendum (P132)','A52'),
 'P248':('1.146.0','Variations addendum (P133)','A52'),
 'P303':('1.146.0','Edit user\'s trade section (`editUserAccess` `sections.trade`, `editUserTradeError`)','A60'),
 'P116':('1.146.0','The payment run setting saved as a pair (`paymentRunSettingsAfterModeChange`)','A76'),
}
SHIPPED.update({
 'P79':('1.147.0','The signer\'s name in emails (`personSignatureName`; web says it already existed)','A49, A69'),
 'P402':('1.147.0','One-off email recipients (`materialOneOffRecipient`, `materialOneOffNeedsName`)','A49'),
 'P403':('1.147.0','One email key for repeated addresses (`materialRecipientEmailKey`, `materialRecipientAdded`)','A49'),
 'P405':('1.147.0','Send retries (`MATERIAL_SEND_RETRY_POLICY`, `materialSendRetryStep`)','A49'),
 'P150':('1.147.0','Offline retry timings (`OFFLINE_RETRY_DELAYS_SECONDS`, `offlineRetryDelaySeconds`)','A81'),
 'P282':('1.147.0','Edit user: the Super Admin (`editUserAccess` `targetIsSuperAdmin`)','A56'),
 'P285':('1.147.0','Add user: when a trade is needed (`inviteNeedsTrade`)','A57'),
 'P165':('1.132.0','Account sync input (`accountTypeSyncState`); web found it already shipped','A55'),
 'P283':('closed','Not a shared rule: the iPhone keeps typed trades on that phone and web has none. Nothing to build','A57'),
})
gone=[]
def drop(m):
    k=m.group(1)
    if k in SHIPPED: gone.append(k); return ''
    return m.group(0)
t=re.sub(r'^\| \d+ \| (P\d+) \|.*\n',drop,t,flags=re.M)
assert sorted(gone)==sorted(SHIPPED),(set(SHIPPED)^set(gone))
anchor="| P236 | 1.143.0 |"
i=t.index(anchor); j=t.index('\n',i)+1
t=t[:j]+''.join(f'| {k} | {v[0]} | {v[1]} | {v[2]} |\n' for k,v in SHIPPED.items())+t[j:]
def rep(a,b):
    global t
    assert t.count(a)==1,(t.count(a),a[:70]); t=t.replace(a,b)
rep('**Checked against web `main` at rulebook 1.143.0**','**Checked against web `main` at rulebook 1.147.0**')
rep("Android's mirror is 1.139.0 (1.140.0 is PR #336). Android does not build on 1.141.0 or later until the owner says so.",
    "Android's mirror is 1.145.0 (PR #358); 1.146.0 and 1.147.0 follow, both approved. Android does not build on later versions until the owner says so. The `#` numbers\nbelow keep their gaps: a missing number has shipped.")
rep('## Already shipped on web main — Android can build (after "Sync rulebook 1.143.0")','## Already shipped on web main — Android can build once the version is synced')
rep('Check first: 1.143.0 added `unbookedLabourInputFromRecords` for the Weekly report, which may already cover part (b).',
    'Part (b) shipped in 1.143.0 (`unbookedLabourInputFromRecords`); the annual-leave rows are still open.')
open(p,'w',encoding='utf-8').write(t)
print('moved',len(gone),'open left',len(re.findall(r'^\| \d+ \| P\d+ \|',t,flags=re.M)))
