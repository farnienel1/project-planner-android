package us.projectplanner.android.di

import android.content.Context
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.flow.map
import us.projectplanner.android.data.AuthRepository
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.RulesWaitedFor
import us.projectplanner.android.rulebook.SandboxRulebookEngine
import javax.inject.Qualifier
import javax.inject.Singleton

/**
 * The one engine as a page asks it ([RulesWaitedFor]): a question put while the rules cannot be asked waits for them. Every view
 * model takes this one, and so does what a page asks through (its editor's words and checks); `PagesWaitForTheRulesTest` holds the
 * view models to it. What runs without a page takes the plain [RulebookEngine], which never waits for "Try again".
 */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class ForPages

@Module
@InstallIn(SingletonComponent::class)
object RulebookModule {
    /** One engine for the whole app: one sandbox, one isolate, the script loaded once. */
    @Provides
    @Singleton
    fun provideRulebookEngine(@ApplicationContext context: Context): RulebookEngine = SandboxRulebookEngine(context)

    @Provides
    @Singleton
    @ForPages
    fun provideRulesForPages(engine: RulebookEngine, auth: AuthRepository): RulebookEngine =
        RulesWaitedFor(engine, whoAsks = { auth.currentUid }, person = auth.user.map { it?.uid })
}
