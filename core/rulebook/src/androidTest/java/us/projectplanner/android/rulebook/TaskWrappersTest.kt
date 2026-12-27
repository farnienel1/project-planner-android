package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The wrappers of TaskRules.kt that `TaskFilterRulesTest` does not call, against the real packed rulebook. Every expected
 * value is what node answered for the same input against `canonical-business.js`. Tasks are reader rows
 * (`parseTaskDocument`: `dueDateMs`, `completedAtMs`…), which the wrappers turn into the rules' shape with [taskRuleRow],
 * and the visibility input is built as `TasksData` builds it.
 */
@RunWith(AndroidJUnit4::class)
class TaskWrappersTest {
    private val engine get() = TestEngine.engine
    private val zone = "Europe/London"
    private val noon = 1_797_076_800_000L // 2026-12-12T12:00:00Z

    private fun role(level: String) =
        objOf("""{"isSuperAdmin":false,"isAdmin":${level == "admin"},"isManager":${level == "manager"},"isOperativeMode":${level == "operative"}}""")

    private val tasks = objsOf(
        """[{"id":"t1","title":"Fix gate","status":"To Do","priority":"High","projectId":"j1","dueDateMs":1796990400000,"createdByUserId":"boss",
              "assignedOperativeIds":["sam"],"assignedManagerIds":[],"items":[{"id":"i1","title":"a"},{"id":"i2","title":"b"}],"completedItemIds":["I1"],
              "completedAtMs":null,"updatedAtMs":1796202000000,"createdAtMs":1796115600000},
            {"id":"t2","title":"Order skip","status":"In Progress","priority":"Low","projectId":"j2","dueDateMs":1797118200000,"createdByUserId":"kim",
              "assignedOperativeIds":[],"assignedManagerIds":["boss"],"items":[],"completedItemIds":[],"completedAtMs":null,"updatedAtMs":null,"createdAtMs":null},
            {"id":"t3","title":"Clean up","status":"Completed","priority":"Urgent","projectId":"j2","dueDateMs":null,"createdByUserId":"ad",
              "assignedOperativeIds":["kim"],"assignedManagerIds":[],"items":[],"completedItemIds":[],"completedAtMs":1796896800000,
              "updatedAtMs":1796896800000,"createdAtMs":null},
            {"id":"t4","title":"Alarm code","status":"To Do","priority":"Normal","projectId":"j3","dueDateMs":null,"createdByUserId":"ad",
              "assignedOperativeIds":[],"assignedManagerIds":[],"items":[],"completedItemIds":[],"completedAtMs":null,"updatedAtMs":null,"createdAtMs":null}]""",
    )

    private val jobs = """[{"id":"j1","managerIds":["other"]},{"id":"j2","managerId":"boss"},{"id":"j3"}]"""
    private val roster = """[{"id":"boss","email":"boss@x.test","firstName":"Bo","lastName":"Ss","role":"manager"},
        {"id":"sam","email":"sam@x.test","firstName":"Sam","lastName":"Lee","role":"operative"},{"id":"ad","email":"ad@x.test","role":"admin","firstName":"Ada"}]"""
    private val operatives = """[{"id":"sam","email":"sam@x.test","isActive":true},{"id":"op-kim","email":"kim@x.test","isActive":true}]"""
    private val managers = """[{"id":"boss","email":"boss@x.test"}]"""

    private fun input(viewer: String, of: List<JsonObject> = tasks) = objOf(
        """{"viewer":$viewer,"tasks":${JsonArray(of)},"jobs":$jobs,"roster":$roster,"operatives":$operatives,"managers":$managers}""",
    )

    private fun ids(rows: List<JsonObject>?) = answered(rows).map { (it["id"] as JsonPrimitive).content }

    @Test fun theTasksListenerIsInTheRegister() = runTest {
        val tasksRow = objOf("""{"id":"tasks","path":"organizations/{orgId}/tasks","scope":"organization","listen":true,"note":""}""")
        assertEquals(tasksRow, engine.liveCollection("tasks"))
        assertEquals(tasksRow, engine.liveCollection("TASKS"))
        assertEquals(null, engine.liveCollection("nope"))
    }

    @Test fun tasksAreReadAndATaskWithoutATitleLeftOut() = runTest {
        val stored = objOf(
            """{"title":"Fix gate","description":"Hinge","status":"In Progress","priority":"High","projectId":"j1",
                "dueDate":{"seconds":1796990400,"nanoseconds":0},"createdByUserId":"boss","createdBy":"Boss","assignedOperativeIds":["sam"],
                "assignedManagerIds":["boss"],"items":[{"id":"i1","title":"Buy hinge"},{"title":"Fit hinge"},{"title":""}],"completedItemIds":["i1"],
                "createdAt":{"seconds":1796115600,"nanoseconds":0},"updatedAt":{"seconds":1796202000,"nanoseconds":0}}""",
        )
        assertEquals(
            objsOf(
                """[{"id":"t1","projectId":"j1","title":"Fix gate","details":null,"createdBy":"Boss","createdByUserId":"boss","status":"In Progress",
                     "priority":"High","assignedOperativeId":null,"assignedManagerId":null,"assignedOperativeIds":["sam"],"assignedManagerIds":["boss"],
                     "dueDateMs":1796990400000,"dueDayKey":"2026-12-11","completedBy":null,"completedAtMs":null,"completionNotes":null,
                     "completionImages":[],"completionFiles":[],"attachedImageURLs":[],"attachedFileURL":null,"attachedFileName":null,
                     "attachedSiteAuditId":null,"attachedSiteAuditTitle":null,
                     "items":[{"id":"i1","idStored":true,"title":"Buy hinge","description":null},
                       {"id":"B73B7475-4032-84E7-888F-CF7F2BCF33A5","idStored":false,"title":"Fit hinge","description":null}],
                     "completedItemIds":["i1"],"organizationId":null,"createdAtMs":1796115600000,"updatedAtMs":1796202000000},
                    {"id":"t2","projectId":"","title":"Sweep","details":null,"createdBy":"","createdByUserId":"","status":"To Do","priority":"Normal",
                     "assignedOperativeId":null,"assignedManagerId":null,"assignedOperativeIds":[],"assignedManagerIds":[],"dueDateMs":null,
                     "dueDayKey":null,"completedBy":null,"completedAtMs":null,"completionNotes":null,"completionImages":[],"completionFiles":[],
                     "attachedImageURLs":[],"attachedFileURL":null,"attachedFileName":null,"attachedSiteAuditId":null,"attachedSiteAuditTitle":null,
                     "items":[],"completedItemIds":[],"organizationId":null,"createdAtMs":null,"updatedAtMs":null}]""",
            ),
            engine.parseTasks(
                listOf(StoredDocument("t1", stored), StoredDocument("t2", objOf("""{"title":"Sweep"}""")), StoredDocument("t3", objOf("""{"status":"To Do"}"""))),
                zone,
            ),
        )
    }

    @Test fun aReadTaskIsPassedUnderTheRulesFieldNames() {
        // A field mapping only (iOS `TaskRulebook.row`): the reader's `…Ms` fields again under the rules' names.
        assertEquals(
            objOf(
                """{"id":"t3","title":"Clean up","status":"Completed","priority":"Urgent","projectId":"j2","dueDateMs":null,"createdByUserId":"ad",
                    "assignedOperativeIds":["kim"],"assignedManagerIds":[],"items":[],"completedItemIds":[],"completedAtMs":1796896800000,
                    "updatedAtMs":1796896800000,"createdAtMs":null,"dueDate":null,"completedAt":1796896800000,"updatedAt":1796896800000,"createdAt":null}""",
            ),
            taskRuleRow(tasks[2]),
        )
        assertEquals(objOf("""{"id":"x","dueDate":null,"completedAt":null,"updatedAt":null,"createdAt":null}"""), taskRuleRow(objOf("""{"id":"x"}""")))
    }

    @Test fun eachViewerSeesTheirTasks() = runTest {
        // A manager: assigned (t2), manages the job (t3 on j2); t1 because they created it; not t4.
        assertEquals(listOf("t1", "t2", "t3"), ids(engine.visibleTasksForViewer(input("""{"role":"manager","id":"boss","email":"boss@x.test"}"""))))
        assertEquals(listOf("t1"), ids(engine.visibleTasksForViewer(input("""{"role":"operative","id":"sam","email":"sam@x.test"}"""))))
        assertEquals(listOf("t1", "t2", "t3", "t4"), ids(engine.visibleTasksForViewer(input("""{"role":"admin","id":"ad","email":"ad@x.test"}"""))))
        // No id and no email: nothing.
        assertEquals(emptyList<String>(), ids(engine.visibleTasksForViewer(input("""{"role":"manager"}"""))))
    }

    @Test fun assignedTasksMatchThePersonByIdOrEmail() = runTest {
        val visible = tasks.take(3)
        assertEquals(listOf("t2"), ids(engine.tasksAssignedToViewer(input("""{"id":"boss","email":"boss@x.test"}""", visible))))
        // A new account with the same email is still Sam.
        assertEquals(listOf("t1"), ids(engine.tasksAssignedToViewer(input("""{"id":"sam-new","email":"SAM@x.test"}"""))))
        // t3 names "kim", but Kim's operative row is "op-kim": no match.
        assertEquals(emptyList<String>(), ids(engine.tasksAssignedToViewer(input("""{"id":"kim-x","email":"kim@x.test"}"""))))
    }

    @Test fun tabsCountsAndOrderAreTheRulebooks() = runTest {
        assertEquals(
            mapOf("t1" to listOf("active", "overdue"), "t2" to listOf("active"), "t3" to listOf("completed"), "t4" to listOf("active")),
            engine.taskTabKeys(tasks, noon, zone),
        )
        assertEquals(emptyMap<String, List<String>>(), engine.taskTabKeys(emptyList(), noon, zone))
        // Due 23:30 UTC on 12 Dec: at 01:00 UTC on the 13th it is overdue in London, still due today in New York.
        val lateNight = 1_797_123_600_000L
        assertEquals(mapOf("t2" to listOf("active", "overdue")), engine.taskTabKeys(listOf(tasks[1]), lateNight, zone))
        assertEquals(mapOf("t2" to listOf("active")), engine.taskTabKeys(listOf(tasks[1]), lateNight, "America/New_York"))

        assertEquals(mapOf("active" to 3, "overdue" to 1, "completed" to 1), engine.taskTabCounts(tasks, noon, zone))

        assertEquals(listOf("t1", "t2", "t4"), ids(engine.sortTasksForTab(listOf(tasks[3], tasks[1], tasks[0]), "active", noon, zone)))
        // Completed: most recently completed (or updated) first.
        assertEquals(listOf("t3", "t1", "t4"), ids(engine.sortTasksForTab(listOf(tasks[0], tasks[2], tasks[3]), "completed", noon, zone)))
    }

    @Test fun accessAndScopeFollowTheRole() = runTest {
        assertEquals(
            mapOf("seesEveryone" to true, "canCreate" to true, "canEdit" to true, "canDelete" to true, "canAct" to true),
            engine.taskAccess(role("admin")),
        )
        assertEquals(
            mapOf("seesEveryone" to true, "canCreate" to true, "canEdit" to true, "canDelete" to false, "canAct" to true),
            engine.taskAccess(role("manager")),
        )
        assertEquals(
            mapOf("seesEveryone" to false, "canCreate" to true, "canEdit" to false, "canDelete" to false, "canAct" to false),
            engine.taskAccess(role("operative")),
        )
        assertEquals(
            mapOf("seesEveryone" to false, "canCreate" to true, "canEdit" to false, "canDelete" to false, "canAct" to true),
            engine.taskAccess(role("operative"), isAssignee = true),
        )

        assertEquals("everyone", engine.taskScopeFor(role("manager"), null))
        assertEquals("mine", engine.taskScopeFor(role("manager"), "mine"))
        assertEquals("everyone", engine.taskScopeFor(role("admin"), "bogus"))
        assertEquals("mine", engine.taskScopeFor(role("operative"), "everyone"))
    }

    @Test fun keyLabelListsAreReadInOrder() = runTest {
        assertEquals(listOf("active" to "Active", "overdue" to "Overdue", "completed" to "Completed"), engine.keyLabelList("TASK_TABS"))
        assertEquals(listOf("mine" to "My tasks", "everyone" to "Everyone"), engine.keyLabelList("TASK_SCOPES"))
        assertEquals(
            listOf("all" to "All", "overdue" to "Overdue", "thisWeek" to "This week", "behindPace" to "Behind pace", "completed" to "Completed"),
            engine.keyLabelList("DEADLINE_TABS"),
        )
        assertEquals(
            listOf("overdue" to "Overdue", "thisWeek" to "This week", "nextWeek" to "Next week", "later" to "Later", "completed" to "Completed"),
            engine.keyLabelList("DEADLINE_GROUPS"),
        )
    }

    @Test fun eachTasksWordsComeFromTheRulebook() = runTest {
        assertEquals(
            mapOf(
                "t1" to TaskWords("To do", "grey", "High", "amber", "1 day overdue", "11 Dec 2026", "red", true, 2, 1),
                "t2" to TaskWords("In progress", "blue", "Low", "grey", "Due today", "12 Dec 2026", "amber", false, 0, 0),
                "t3" to TaskWords("Completed", "green", "Urgent", "red", "Completed 10 Dec", null, "grey", false, 0, 0),
                "t4" to TaskWords("To do", "grey", "Normal", "blue", "No due date", null, "grey", false, 0, 0),
            ),
            engine.taskWords(tasks, noon, zone),
        )
        assertEquals(emptyMap<String, TaskWords>(), engine.taskWords(emptyList(), noon, zone))
    }

    @Test fun peopleAndAssigneesAreNamedByTheRulebook() = runTest {
        // Kim's operative row has no account: their key is their email.
        assertEquals(
            mapOf("boss" to "account:boss", "sam" to "account:sam", "ad" to "account:ad", "op-kim" to "email:kim@x.test"),
            engine.taskPersonKeys(objOf("""{"managers":$managers,"operatives":$operatives,"roster":$roster}""")),
        )
        // A manager with a row on both lists is one person, by either id; an id no list has stands for itself.
        val both = engine.taskPersonKeys(
            objOf(
                """{"managers":[{"id":"mg-1","email":"Max@x.test","linkedUserId":"max"}],"operatives":[{"id":"max","email":"max@x.test"},{"id":"op-kim","email":"kim@x.test"}],
                "roster":[{"id":"max","email":"max@x.test"}]}""",
            ),
        )!!
        assertEquals(listOf("account:max", "account:max", "email:kim@x.test", "id:gone"), listOf("MG-1", " max", "op-kim", "Gone").map(both::taskPersonOf))
        assertEquals(
            listOf("Bo Ss" to false, "Removed user" to true, "Removed user" to true, "x@y.test" to false, "Kim" to false),
            engine.taskAssigneeDisplay(
                listOf(
                    objsOf(roster)[0],
                    null,
                    objOf("""{"name":"Deleted user"}"""),
                    objOf("""{"email":"x@y.test"}"""),
                    objOf("""{"name":"Kim","email":""}"""),
                ),
            ),
        )
        assertEquals(emptyList<Pair<String, Boolean>>(), engine.taskAssigneeDisplay(emptyList()))
    }

    @Test fun datesTicksAndJobManagers() = runTest {
        assertEquals("5 Dec", engine.taskShortDateText("2026-12-05"))
        assertEquals("", engine.taskShortDateText("5 Dec"))

        // Ticked ids match without case or spaces; an empty id is never ticked.
        assertEquals(listOf(true, false, false, true), engine.taskItemsTicked(tasks[0], listOf("i1", "i2", "", " I1 ")))
        assertEquals(emptyList<Boolean>(), engine.taskItemsTicked(tasks[0], emptyList()))

        assertEquals(
            listOf("a", "b", "c", "d"),
            engine.jobManagerIds(objOf("""{"managerIds":["a","A"],"managerId":" b ","assignedManagerUserIds":["c"],"managerUserIds":["b","d"]}""")),
        )
        assertEquals(emptyList<String>(), engine.jobManagerIds(objOf("{}")))
    }
}
