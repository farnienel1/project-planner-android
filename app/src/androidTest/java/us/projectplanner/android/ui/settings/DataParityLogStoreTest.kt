package us.projectplanner.android.ui.settings

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** This phone's data-check log (iOS `UserDefaults` `pp.dataParity.v1.{orgId}`): per organisation, rows kept as they are. */
@RunWith(AndroidJUnit4::class)
class DataParityLogStoreTest {
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private fun prefs() = context.getSharedPreferences("data_check", Context.MODE_PRIVATE)

    @Before @After fun clear() {
        prefs().edit().clear().commit()
    }

    private fun entry(atMs: Long, summary: String) = JsonObject(mapOf(
        "atMs" to JsonPrimitive(atMs), "trigger" to JsonPrimitive("manual"), "summary" to JsonPrimitive(summary),
    ))

    @Test fun savedRowsReadBackAsTheyWere() {
        val store = SharedPreferencesDataParityLogStore(context)
        val log = listOf(entry(1, "a"), entry(2, "b"))
        store.save("org-1", log)
        assertEquals(log, SharedPreferencesDataParityLogStore(context).load("org-1"))
    }

    @Test fun oneLogPerOrganisationUnderTheTrimmedIdAsOnIos() {
        val store = SharedPreferencesDataParityLogStore(context)
        store.save(" org-1 ", listOf(entry(1, "a")))
        store.save("org-2", listOf(entry(2, "b")))
        assertEquals(listOf(entry(1, "a")), store.load("org-1"))
        assertEquals(listOf(entry(2, "b")), store.load("org-2"))
        assertEquals(setOf("pp.dataParity.v1.org-1", "pp.dataParity.v1.org-2"), prefs().all.keys)
    }

    @Test fun noLogOrAnUnreadableOneReadsAsEmpty() {
        val store = SharedPreferencesDataParityLogStore(context)
        assertEquals(emptyList<JsonObject>(), store.load("org-1"))
        prefs().edit().putString("pp.dataParity.v1.org-1", "not json").commit()
        assertEquals(emptyList<JsonObject>(), store.load("org-1"))
        prefs().edit().putString("pp.dataParity.v1.org-1", "[1, {\"atMs\": 3}]").commit()
        assertEquals(listOf(JsonObject(mapOf("atMs" to JsonPrimitive(3)))), store.load("org-1"))
    }
}
