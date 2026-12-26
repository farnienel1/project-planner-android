package us.projectplanner.android.ui.site

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.KeptSignature

/** The signatures kept to sync, on the phone itself: they outlive the object that wrote them. */
@RunWith(AndroidJUnit4::class)
class SharedPreferencesKeptSignaturesTest {
    private fun kept() = SharedPreferencesKeptSignatures(ApplicationProvider.getApplicationContext())

    @Before @After fun empty() = kept().let { it.remove(it.all()) }

    @Test fun theyAreThereWhenTheAppOpensAgain() {
        val one = KeptSignature("org1", "u1", "job, \"A\"", "I1", "S1")
        val two = one.copy(issueId = "I2", signatureId = "S2")
        kept().add(one)
        kept().add(two)
        kept().add(one)
        assertEquals(setOf(one, two), kept().all())
        kept().remove(setOf(one))
        assertEquals(setOf(two), kept().all())
        kept().remove(setOf(two))
        assertTrue(kept().all().isEmpty())
    }
}
