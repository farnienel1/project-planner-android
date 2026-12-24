package us.projectplanner.android.ui.pay

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** The note of an export that has not finished, on the phone itself: it outlives the object that wrote it. */
@RunWith(AndroidJUnit4::class)
class SharedPreferencesUnfinishedExportsTest {
    private fun kept() = SharedPreferencesUnfinishedExports(ApplicationProvider.getApplicationContext())

    @Before @After fun empty() = kept().clear()

    @Test fun theNamesAreThereWhenTheAppOpensAgain() {
        val names = listOf("Luke \"LB\" Baldino", "Ann, Wood (30 Nov – 6 Dec 2026)")
        kept().start("ada/org1", names)
        assertEquals(names, kept().names("ada/org1"))
        assertNull(kept().names("ada/org2"))
        kept().start("ada/org1", listOf("Zoe"))
        kept().start("bob/org1", names)
        assertEquals(listOf("Zoe"), kept().names("ada/org1"))
        kept().end("ada/org1")
        assertNull(kept().names("ada/org1"))
        assertEquals(names, kept().names("bob/org1"))
        kept().clear()
        assertNull(kept().names("bob/org1"))
    }
}
