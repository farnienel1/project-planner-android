package us.projectplanner.android.di

import android.content.Context
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.SandboxRulebookEngine
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object RulebookModule {
    /** One engine for the whole app: one sandbox, one isolate, the script loaded once. */
    @Provides
    @Singleton
    fun provideRulebookEngine(@ApplicationContext context: Context): RulebookEngine = SandboxRulebookEngine(context)
}
