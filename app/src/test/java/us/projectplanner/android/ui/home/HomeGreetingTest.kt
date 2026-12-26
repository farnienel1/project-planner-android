package us.projectplanner.android.ui.home

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Test
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.SignedInPerson
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine

/**
 * Whom Home greets when the account has no first name (iOS `HomeView.greetingFirstName`): the email's first part, as the
 * rulebook's `settingsHeaderText` words it (its real answers: `AccountWrappersTest`), and the avatar beside it.
 */
class HomeGreetingTest {
    /** The emails the rulebook was asked about, each with the names given beside it. */
    private val asked = mutableListOf<List<String?>>()

    private inner class Engine(private val answers: Boolean = true) : RulebookEngine {
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { call(it.function, it.args, false) }
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer {
            if (!answers) return RuleAnswer.NoAnswer("not canned")
            if (function == "safeExternalUrl") return RuleAnswer.Value(args[0])
            if (function != "settingsHeaderText") return RuleAnswer.NoAnswer("not canned")
            val input = args[0].jsonObject
            fun given(name: String) = (input[name] as? JsonPrimitive)?.takeIf { it.isString }?.content
            asked += listOf(given("email"), given("firstName"), given("surname"))
            return RuleAnswer.Value(JsonObject(mapOf(
                "displayName" to JsonPrimitive("Jo.smith (rulebook)"), "organizationLine" to JsonPrimitive("-"),
                "roleBadge" to JsonPrimitive("Admin"), "initials" to JsonPrimitive("JO"),
            )))
        }
    }

    private fun session(vararg user: Pair<String, String>, email: String? = "sign.in@example.test") = Session(
        "u1", email, "org1", "Acme", "Europe/London", "admin", JsonObject(user.associate { (k, v) -> k to JsonPrimitive(v) }), JsonObject(emptyMap()),
    )

    @Test fun aFirstNameNeedsNoEmail() = runTest {
        assertEquals(null, greetingFromEmail(Engine(), session("firstName" to "Ada", "email" to "jo.smith@x.com")))
        assertEquals(emptyList<List<String?>>(), asked)
    }

    @Test fun withNoFirstNameTheEmailsFirstPartIsTheRulebooks() = runTest {
        // A surname alone is not a first name: the iPhone greets with the email.
        assertEquals("Jo.smith (rulebook)", greetingFromEmail(Engine(), session("firstName" to " ", "surname" to "Smith", "email" to "jo.smith@x.com")))
        assertEquals("Jo.smith (rulebook)", greetingFromEmail(Engine(), session()))
        assertEquals(listOf(listOf("jo.smith@x.com", null, null), listOf("sign.in@example.test", null, null)), asked)
    }

    @Test fun withNoEmailOrNoAnswerNothingIsMadeUp() = runTest {
        assertEquals(null, greetingFromEmail(Engine(), session(email = null)))
        assertEquals(null, greetingFromEmail(Engine(answers = false), session()))
    }

    /** Known issue #1160: the avatar is drawn from the person as they are now ([us.projectplanner.android.data.signedInPerson]), not the session's copy. */
    @Test fun theAvatarIsThePersonsPhotoAndLetters() = runTest {
        val before = SignedInPerson("Ada", "Lee", "Ada Lee", null)
        assertEquals(HomeAvatar("AL", null), homeAvatar(Engine(), before, "ada@example.test"))
        val after = before.copy(photoUrl = "https://photos.test/new.jpg")
        assertEquals(HomeAvatar("AL", "https://photos.test/new.jpg"), homeAvatar(Engine(), after, "ada@example.test"))
        assertEquals("no answer about the link: no avatar is made up", null, homeAvatar(Engine(answers = false), after, null))
    }

    /** Known issue #167: the letters of the iPhone (`HomeView.profileInitials`) and the website (`UserAvatar`). */
    @Test fun theLettersAreTheFirstNamesAndTheSurnames() {
        fun letters(first: String?, surname: String?, email: String? = "jo.smith@x.com") = homeInitials(SignedInPerson(first, surname, "Whatever Else", null), email)
        assertEquals("a first name of two words", "JS", letters("John Paul", "Smith"))
        assertEquals("A", letters(" ana ", null))
        assertEquals("S", letters(" ", "Smith"))
        assertEquals("no name: the email's first two", "JO", letters(null, ""))
        assertEquals("", letters(null, null, null))
    }
}
