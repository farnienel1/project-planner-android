package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** FormerPeopleRules.kt (RULEBOOK §11, 1.59.0) against the real packed rulebook; expected values as web's `canonical.test.ts`. */
@RunWith(AndroidJUnit4::class)
class FormerPeopleRulesTest {
    private val engine get() = TestEngine.engine

    private suspend fun former(vararg documents: Pair<String, String>) =
        engine.parseFormerPeople(documents.map { (id, data) -> StoredDocument(id, objOf(data)) })!!

    private suspend fun jane() = former("old-1" to """{"displayName":"Jane Smith","email":"jane@x.test","personIds":["old-1","PH-OLD"]}""")

    @Test fun onlyWhoHadTheEmailAndIsNotLinkedYetIsOffered() = runTest {
        val nobodysEmail = former("old-2" to """{"displayName":"Deleted user","email":"","personIds":["old-2"]}""")
        val offered = engine.formerPeopleForEmail(" JANE@x.test ", jane() + nobodysEmail, emptyList())!!
        assertEquals(listOf("old-1"), offered.map { it.text("id") })
        val linked = objOf("""{"id":"n","email":"n@x.test","formerUserIds":["old-1","PH-OLD"]}""")
        assertEquals("somebody goes by both ids already", emptyList<Any>(), engine.formerPeopleForEmail("jane@x.test", jane(), listOf(linked)))
        assertEquals(emptyList<Any>(), engine.formerPeopleForEmail("other@x.test", jane(), emptyList()))
    }

    @Test fun theOfferIsInTheRulebooksWords() = runTest {
        val offer = engine.formerPersonOffer(jane())!!
        assertEquals("Jane Smith used this email before they were deleted. Link their old bookings, leave and history to this person?", offer.message)
        assertEquals(listOf("This email belonged to a former person", "Link their old records", "Keep separate"), listOf(offer.title, offer.link, offer.keepSeparate))
    }

    @Test fun theLinkAddsTheirIdsAndNothingElse() = runTest {
        val write = engine.formerPersonLinkWriteFields("new-1", jane(), "admin")!!.value!!
        assertEquals(mapOf("formerUserIds" to listOf("old-1", "PH-OLD")), write.arrayUnion)
        assertEquals(objOf("""{"updatedBy":"admin","updatedFrom":"android"}"""), write.set)
        assertEquals("nobody to link: nothing to write", Answered<FormerPersonLinkWrite>(null), engine.formerPersonLinkWriteFields("new-1", emptyList(), "admin"))
        assertTrue(engine.textConstant("DELETED_PEOPLE_COLLECTION") == "deletedPeople")
    }
}
