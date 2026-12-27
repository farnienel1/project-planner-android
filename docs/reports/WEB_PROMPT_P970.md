# Web prompt P970: the task picker as one question a phone can ask (after launch)

For a website session. Nothing stored is wrong today; this keeps the three apps from drifting apart.

`lib/canonical/taskPeople.ts` has `isTaskPersonSelected` and `toggleTaskPerson`. Both take a `TaskPersonIndex`, an object with functions,
so they can't be called through the packed script with JSON. The website calls them; the iPhone (`TaskPeopleRulebook.pickerPeople`,
`isSelected`, `toggle`) and Android (`TaskEditController.people`, `togglePerson`, known issue #1830) ask `taskPersonKeys` and compare the keys
themselves. Under how many headings somebody on both lists stands is in no rulebook function, and differs: once, under Managers, on the iPhone's
New task and on Android; under both, ticked in both, in the website's two tabs (`TaskPeopleField.tsx`) and on the iPhone's Edit task. First question
for the owner: once, or under both.

Wanted, JSON in and JSON out:

1. `taskPickerPeople({ managers, operatives, roster, managerIds, operativeIds })` → `{ managers: [{ id, on }], operatives: [{ id, on }] }`: the rows
   offered (`taskAssigneeCandidates`), one per person (across both lists, or within each: the owner's answer); then whoever is on the task and in no row offered; `on`
   when any row of that person is on the task.
2. `taskPickerToggle({ managers, operatives, roster, managerIds, operativeIds, kind, id })` → `{ managerIds, operativeIds }`, as `toggleTaskPerson`.
3. Contract cases: a manager with a row on both lists, ticked by either; an older task with both rows; two removed people; ids in other capitals.
