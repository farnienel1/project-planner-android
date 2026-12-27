# Web prompt P970: the task picker as one question a phone can ask (after launch)

For a website session. Nothing is wrong today; this keeps the three apps from drifting apart later.

`lib/canonical/taskPeople.ts` has `isTaskPersonSelected` and `toggleTaskPerson`. Both take a `TaskPersonIndex`, an object with functions,
so they can't be called through the packed script with JSON. The website calls them; the iPhone (`TaskPeopleRulebook.pickerPeople`,
`isSelected`, `toggle`) and Android (`TaskEditController.people`, `togglePerson`, known issue #1830) ask `taskPersonKeys` and compare the keys
themselves. "Somebody on both lists is shown under Managers only" stands in no rulebook function: it is in `lib/tasks/taskAssigneePeople.ts`
(`peopleForTaskPicker`) and in the iPhone's copy.

Wanted, JSON in and JSON out:

1. `taskPickerPeople({ managers, operatives, roster, managerIds, operativeIds })` → `{ managers: [{ id, on }], operatives: [{ id, on }] }`: the rows
   offered (`taskAssigneeCandidates`), one per person across both lists, Managers first; then whoever is on the task and in no row offered; `on`
   when any row of that person is on the task.
2. `taskPickerToggle({ managers, operatives, roster, managerIds, operativeIds, kind, id })` → `{ managerIds, operativeIds }`, as `toggleTaskPerson`.
3. Contract cases: a manager with a row on both lists, ticked by either; an older task with both rows; two removed people; ids in other capitals.
