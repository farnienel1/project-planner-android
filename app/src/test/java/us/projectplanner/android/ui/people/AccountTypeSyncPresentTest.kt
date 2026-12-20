package us.projectplanner.android.ui.people

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import us.projectplanner.android.data.AccountTypeSyncNotice

/**
 * The partly saved user type notice keeps the data layer's state and names each person as iOS (name, else email), with
 * the id Edit user opens (iOS `directEditUser`).
 */
class AccountTypeSyncPresentTest {
    private fun person(id: String, name: String?, email: String) = JsonObject(buildMap {
        put("id", JsonPrimitive(id))
        put("email", JsonPrimitive(email))
        name?.let { put("displayName", JsonPrimitive(it)) }
    })

    @Test fun theStatesPassThrough() {
        assertEquals(AccountTypeSyncUi.Loading, accountTypeSyncUi(AccountTypeSyncNotice.Loading))
        assertEquals(AccountTypeSyncUi.RulesUnavailable, accountTypeSyncUi(AccountTypeSyncNotice.RulesUnavailable))
        assertEquals(AccountTypeSyncUi.Hidden, accountTypeSyncUi(AccountTypeSyncNotice.Hidden))
    }

    @Test fun eachPersonIsNamedOrElseTheirEmail() {
        val notice = AccountTypeSyncNotice.Shown(listOf(person("mia", "Mia Manager", "mia@example.test"), person("una", "  ", "una@example.test")), "Partly saved")
        assertEquals(
            AccountTypeSyncUi.Shown("Partly saved", listOf(NoticePerson("mia", "Mia Manager"), NoticePerson("una", "una@example.test"))),
            accountTypeSyncUi(notice),
        )
    }
}
