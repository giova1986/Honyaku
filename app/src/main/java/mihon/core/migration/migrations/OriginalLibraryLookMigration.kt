package mihon.core.migration.migrations

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoSet
import dev.zacsweers.metro.Inject
import mihon.core.migration.Migration
import mihon.core.migration.MigrationContext
import tachiyomi.domain.library.service.LibraryPreferences

/** Gives installs that had the streaming look (version 40) the original library layout back. */
@Inject
@ContributesIntoSet(AppScope::class)
class OriginalLibraryLookMigration(
    private val libraryPreferences: LibraryPreferences,
) : Migration {
    override val version: Float = 41f

    override suspend fun invoke(migrationContext: MigrationContext): Boolean {
        if (migrationContext.previousVersion == 40) {
            libraryPreferences.displayMode.delete()
            libraryPreferences.downloadBadge.delete()
        }
        return true
    }
}
