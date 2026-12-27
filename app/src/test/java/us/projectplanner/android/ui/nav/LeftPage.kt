package us.projectplanner.android.ui.nav

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import us.projectplanner.android.data.LateReason

/**
 * The page of [model], open until [leave] and again after [open]; [said]: what the app has said over itself in this visit's place
 * ([OpenPages.sayWhatFailed]). [modelScope] is the model's own: cancelled, its model has gone with the person's access.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class LeftPage(private val scope: TestScope, model: SaysWhatFailed, modelScope: CoroutineScope = scope.backgroundScope) {
    constructor(scope: TestScope, failed: Flow<LateReason?>, unread: Flow<LateReason?> = flowOf(null), told: () -> Unit) : this(scope, failed, unread, told, scope.backgroundScope)

    constructor(scope: TestScope, failed: Flow<LateReason?>, unread: Flow<LateReason?> = flowOf(null), told: () -> Unit, modelScope: CoroutineScope) : this(
        scope,
        object : SaysWhatFailed {
            override val failed = failed
            override val unread = unread
            override fun failedTold() = told()
        },
        modelScope,
    )

    private val page = Page("page")
    private val pages = OpenPages(afterwards = scope.backgroundScope)
    val said = mutableListOf<LateReason>()

    init {
        open()
        pages.sayWhatFailed(model, modelScope, page) { said += it }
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
