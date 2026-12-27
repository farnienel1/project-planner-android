package us.projectplanner.android.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Ends [models] and waits until nothing of theirs runs any more: before a test gives `Dispatchers.Main` back. A file's thread still
 * finishing just then fails the test now and then ("Dispatchers.Main is used concurrently with setting it"). It waits in real
 * time, ten seconds at most, so a test that failed with a file still on its way tells its own failure.
 */
internal fun endAll(models: List<ViewModel>) {
    runBlocking {
        models.forEach { it.viewModelScope.cancel() }
        withTimeoutOrNull(10_000) { models.forEach { it.viewModelScope.coroutineContext.job.join() } }
    }
}

/**
 * Ends [model] with this test, whether it passed or failed. For a page that waits for midnight as long as it is open: `runTest`
 * runs what is left in the test's time once its body is done, and that wait is never done, so the test would hang. The test's
 * [TestScope.backgroundScope] is ended before that, and [model] with it.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun TestScope.endsWithTheTest(model: ViewModel) {
    backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
        try { awaitCancellation() } finally { model.viewModelScope.cancel() }
    }
}
