package us.projectplanner.android.ui.nav

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import us.projectplanner.android.data.LateReason

/** The page of [model], open until [leave] and again after [open]; [said]: what the app has said over itself in this visit's place ([OpenPages.sayWhatFailed]). */
@OptIn(ExperimentalCoroutinesApi::class)
internal class LeftPage(private val scope: TestScope, model: SaysWhatFailed) {
    constructor(scope: TestScope, failed: Flow<LateReason?>, unread: Flow<LateReason?> = flowOf(null), told: () -> Unit) : this(
        scope,
        object : SaysWhatFailed {
            override val failed = failed
            override val unread = unread
            override fun failedTold() = told()
        },
    )

    private val page = Page("page")
    private val pages = OpenPages()
    val said = mutableListOf<LateReason>()

    init {
        open()
        pages.sayWhatFailed(model, scope.backgroundScope, page) { said += it }
        scope.runCurrent()
    }

    fun open() {
        pages.now(listOf(page))
        scope.runCurrent()
        said.clear()
    }

    fun leave() {
        pages.now(emptyList())
        scope.runCurrent()
    }
}
