package us.projectplanner.android.ui.report

import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.rulebook.Answered
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.ui.site.PictureLoad
import us.projectplanner.android.ui.site.ReportPicture
import java.io.File

/** The Weekly report's logo ([WeeklyReportLogo]): asked for beside the company name, alone when the name is too long, or left out. */
@RunWith(AndroidJUnit4::class)
class WeeklyReportLogoTest {
    /** `documentBrandRow` in the shape the script gives; a name of more than 20 letters does not fit. */
    private class Engine(private val answers: Boolean = true) : RulebookEngine {
        val names = mutableListOf<String>()
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer {
            if (!answers || function != "documentBrandRow") return RuleAnswer.NoAnswer("silent: $function")
            val name = args[0].jsonObject.getValue("name").jsonPrimitive.content.also(names::add)
            val lines = if (name.isEmpty()) "" else """{"text":"${name.take(20)}","baseline":31}"""
            val rest = if (name.length > 20) "\"${name.drop(20)}\"" else ""
            return RuleAnswer.Value(
                Json.parseToJsonElement(
                    """{"x":650,"width":164,"height":52,"logo":{"x":654,"y":4,"w":44,"h":44},"tile":{"x":650,"y":0,"w":52,"h":52},"badge":null,
                    "name":{"x":714,"size":14,"lineHeight":17,"width":100,"lines":[$lines]},"nameRest":[$rest]}""",
                ),
            )
        }
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { call(it.function, it.args, false) }
    }

    private val file = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "weekly-logo-test.png")

    private fun logo(engine: Engine, drawable: Boolean = true, url: Answered<String>? = Answered("https://example.com/logo.png"), load: PictureLoad? = null) =
        WeeklyReportLogo(engine, {
            load ?: PictureLoad.Loaded(ReportPicture(file, 40, 40, drawable)).also { _ ->
                file.outputStream().use { Bitmap.createBitmap(40, 40, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }.compress(Bitmap.CompressFormat.PNG, 100, it) }
            }
        }) { url }

    @Test fun theNameStandsBesideTheLogo() = runBlocking {
        val engine = Engine()
        val brand = logo(engine).brand("Raccord")!!
        assertEquals(listOf("Raccord"), brand.row.lines.map { it.text })
        assertEquals(listOf("Raccord"), engine.names)
        assertFalse("the downloaded copy is removed", file.exists())
    }

    @Test fun aNameThatDoesNotFitIsLeftToTheHeading() = runBlocking {
        val engine = Engine()
        val brand = logo(engine).brand("Raccord Mechanical and Electrical Contractors")!!
        assertTrue(brand.row.lines.isEmpty())
        assertNotNull(brand.row.logo)
        assertEquals("asked again for the logo alone", "", engine.names.last())
    }

    @Test fun withoutALogoTheHeadingHasTheNameOnly() = runBlocking {
        assertNull("none stored", logo(Engine(), url = Answered(null)).brand("Raccord"))
        assertNull("not loaded", logo(Engine(), load = PictureLoad.Missing()).brand("Raccord"))
        assertNull("a file the phone cannot read", logo(Engine(), drawable = false).brand("Raccord"))
        assertNull("no answer from the rulebook", logo(Engine(answers = false)).brand("Raccord"))
        assertFalse(file.exists())
    }

    /** The page's heading shows the logo itself; with none it says WEEKLY REPORT there. */
    @Test fun thePageHeadingHasTheLogoOnItsOwn() = runBlocking {
        val engine = Engine()
        assertNotNull(logo(engine).heading())
        assertTrue("the heading needs no place from the rulebook", engine.names.isEmpty())
        assertFalse("the downloaded copy is removed", file.exists())
        assertNull("none stored", logo(engine, url = Answered(null)).heading())
        assertNull("not loaded", logo(engine, load = PictureLoad.Missing()).heading())
        assertNull("a file the phone cannot read", logo(engine, drawable = false).heading())
        assertFalse(file.exists())
    }
}
