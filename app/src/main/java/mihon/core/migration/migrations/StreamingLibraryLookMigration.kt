package mihon.core.migration.migrations

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoSet
import dev.zacsweers.metro.Inject
import mihon.core.migration.Migration
import mihon.core.migration.MigrationContext
import tachiyomi.domain.library.model.LibraryDisplayMode
import tachiyomi.domain.library.service.LibraryPreferences

/** Moves existing installs to the cover grid with download badges, which new installs get by default. */
@Inject
@ContributesIntoSet(AppScope::class)
class StreamingLibraryLookMigration(
    private val libraryPreferences: LibraryPreferences,
) : Migration {
    override val version: Float = 40f

    override suspend fun invoke(migrationContext: MigrationContext): Boolean {
        libraryPreferences.displayMode.set(LibraryDisplayMode.ComfortableGrid)
        libraryPreferences.downloadBadge.set(true)
        return true
    }
}
