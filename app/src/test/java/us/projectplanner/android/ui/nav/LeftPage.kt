package us.projectplanner.android.ui.nav

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import us.projectplanner.android.data.LateReason

/** A page of [model]'s, open until [leave]; [said]: what the app says over itself because the page cannot ([OpenPages.sayWhatFailed]). */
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
    private val pages = OpenPages().apply { now(listOf(page)) }
    val said = mutableListOf<LateReason>()

    init {
        pages.sayWhatFailed(model, scope.backgroundScope, page) { said += it }
        scope.runCurrent()
    }

    fun leave() {
        scope.runCurrent()
        pages.now(emptyList())
        scope.runCurrent()
    }
}
