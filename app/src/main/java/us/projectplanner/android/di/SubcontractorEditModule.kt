package us.projectplanner.android.di

import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import us.projectplanner.android.data.DocumentReader
import us.projectplanner.android.data.SubcontractorFirmEditing
import us.projectplanner.android.data.SubcontractorFirmEditor
import us.projectplanner.android.data.offline.Connectivity
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.rulebook.RulebookEngine
import javax.inject.Singleton

/** The sub contractor firm and operative editors (parity A46): online only, through `subcontractorFirmFields` and the one writer. */
@Module
@InstallIn(SingletonComponent::class)
object SubcontractorEditModule {
    @Provides @Singleton
    fun provideSubcontractorFirmEditing(
        @ForPages engine: RulebookEngine,
        writer: FirestoreWriter,
        reader: DocumentReader,
        connectivity: Connectivity,
    ): SubcontractorFirmEditing = SubcontractorFirmEditor(engine, writer, reader, connectivity.isOnline)
}
