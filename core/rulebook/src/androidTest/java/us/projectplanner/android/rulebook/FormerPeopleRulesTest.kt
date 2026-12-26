package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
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
        val offered = engine.formerPeopleForEmail(" JANE@x.test ", jane() + nobodysEmail, emptyList(), null)!!
        assertEquals(listOf("old-1"), offered.map { it.text("id") })
        val linked = objOf("""{"id":"n","email":"n@x.test","formerUserIds":["old-1","PH-OLD"]}""")
        assertEquals("somebody goes by both ids already", emptyList<Any>(), engine.formerPeopleForEmail("jane@x.test", jane(), listOf(linked), null))
        assertEquals(emptyList<Any>(), engine.formerPeopleForEmail("other@x.test", jane(), emptyList(), null))
    }

    @Test fun theOfferIsInTheRulebooksWords() = runTest {
        val offer = engine.formerPersonOffer(jane())!!
        assertEquals("Jane Smith used this email before they were deleted. Link their old bookings, leave and history to this person?", offer.message)
        assertEquals(listOf("This email belonged to a former person", "Link their old records", "Keep separate"), listOf(offer.title, offer.link, offer.keepSeparate))
    }

    @Test fun theLinkAddsTheirIdsAndNothingElse() = runTest {
        val write = engine.formerPersonLinkWriteFields("new-1", jane(), emptyList(), emptyList(), "admin")!!.value!!
        assertEquals(mapOf("formerUserIds" to listOf("old-1", "PH-OLD")), write.arrayUnion)
        assertEquals(objOf("""{"updatedBy":"admin","updatedFrom":"android"}"""), write.set)
        assertEquals("nobody to link: nothing to write", Answered<FormerPersonLinkWrite>(null), engine.formerPersonLinkWriteFields("new-1", emptyList(), emptyList(), emptyList(), "admin"))
        assertTrue(engine.textConstant("DELETED_PEOPLE_COLLECTION") == "deletedPeople")
    }

    /** Every case of web's own test of 1.187.0 (the packed contract has no sample of this function). */
    @Test fun anIdSomebodyElseGoesByIsLeftOutAndPeopleNotReadLinkNothing() = runTest {
        suspend fun ids(vararg roster: String) =
            engine.formerPersonLinkWriteFields("new-1", jane(), roster.map(::objOf), emptyList(), "admin")!!.value?.arrayUnion?.get("formerUserIds")
        val colleague = """{"id":"cal","formerUserIds":["PH-OLD"]}"""
        assertEquals(listOf("old-1"), ids(colleague))
        assertEquals("one id is still nobody's: offered", 1, engine.formerPeopleForEmail("jane@x.test", jane(), listOf(objOf(colleague)), emptyList())!!.size)
        assertEquals("their own row holds nothing against them", listOf("old-1", "PH-OLD"), ids("""{"id":"NEW-1","formerUserIds":["ph-old"]}"""))
        assertEquals(listOf("old-1", "PH-OLD"), ids())
        assertEquals("both are somebody's", null, ids(colleague, """{"id":"old-1"}"""))
        assertEquals("somebody known by their id alone", listOf("PH-OLD"), ids("""{"id":"OLD-1"}"""))
        assertEquals(Answered<FormerPersonLinkWrite>(null), engine.formerPersonLinkWriteFields("new-1", jane(), roster = null, emptyList(), "admin"))
        assertEquals("Their old records could not be linked — link them in Settings → Data health.", engine.formerPersonLinkFailedNote())
    }

    /** Accounts as `parseUserDocument` reads them hold the ids the rule looks at, each on its own row. */
    @Test fun aStoredColleagueReadByTheAppHoldsTheirIds() = runTest {
        val stored = listOf(
            StoredDocument("cal", objOf("""{"email":"cal@x.test","organizationId":"org","formerUserIds":["ph-old"]}""")),
            StoredDocument("cal-2", objOf("""{"email":"cal@x.test","organizationId":"org","formerUserIds":["OLD-1"]}""")),
        )
        val people = engine.parseUsers(stored, null, "Europe/London")!!
        assertEquals(2, people.size)
        assertEquals(listOf("old-1"), engine.formerPersonLinkWriteFields("new-1", jane(), people.take(1), emptyList(), "admin")!!.value!!.arrayUnion["formerUserIds"])
        assertEquals(Answered<FormerPersonLinkWrite>(null), engine.formerPersonLinkWriteFields("new-1", jane(), people, emptyList(), "admin"))
        val secondLogin = objOf("""{"id":"dot","sameEmailUserIds":["OLD-1"]}""")
        assertEquals("a second login linked to somebody is theirs too", listOf("PH-OLD"), engine.formerPersonLinkWriteFields("new-1", jane(), listOf(secondLogin), emptyList(), "admin")!!.value!!.arrayUnion["formerUserIds"])
    }

    /** 1.192.0: an id that is a colleague's Operatives entry is neither offered nor linked; their own entry and one of nobody are. */
    @Test fun anIdThatIsAColleaguesOperativesEntryIsLeftOut() = runTest {
        fun entry(id: String, data: String) = formerPersonLinkEntry(StoredDocument(id, objOf(data)))
        val cals = entry("PH-OLD", """{"id":"other","email":"cal@x.test","linkedUserId":"cal","firstName":"Cal"}""")
        assertEquals(objOf("""{"id":"PH-OLD","email":"cal@x.test","linkedUserId":"cal"}"""), cals)
        val roster = listOf(objOf("""{"id":"cal","email":"cal@x.test"}"""))
        suspend fun ids(vararg entries: JsonObject) =
            engine.formerPersonLinkWriteFields("new-1", jane(), roster, entries.toList(), "admin")!!.value?.arrayUnion?.get("formerUserIds")
        assertEquals(listOf("old-1"), ids(cals))
        assertEquals("their own entry", listOf("old-1", "PH-OLD"), ids(entry("PH-OLD", """{"email":"jane@x.test"}""")))
        assertEquals("one id is still nobody's: offered", 1, engine.formerPeopleForEmail("jane@x.test", jane(), roster, listOf(cals))!!.size)
        val both = listOf(cals, entry("old-1", """{"email":"cal@x.test","linkedUserId":"cal"}"""))
        assertEquals(emptyList<Any>(), engine.formerPeopleForEmail("jane@x.test", jane(), roster, both))
        assertEquals("entries not read: nothing is linked", Answered<FormerPersonLinkWrite>(null), engine.formerPersonLinkWriteFields("new-1", jane(), roster, null, "admin"))
    }
}
