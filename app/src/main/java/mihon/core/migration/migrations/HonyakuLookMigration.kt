package mihon.core.migration.migrations

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoSet
import dev.zacsweers.metro.Inject
import eu.kanade.domain.ui.UiPreferences
import eu.kanade.domain.ui.model.AppTheme
import mihon.core.migration.Migration
import mihon.core.migration.MigrationContext

/** Moves installs that were on the old Monet default to the Honyaku colours. */
@Inject
@ContributesIntoSet(AppScope::class)
class HonyakuLookMigration(
    private val uiPreferences: UiPreferences,
) : Migration {
    override val version: Float = 42f

    override suspend fun invoke(migrationContext: MigrationContext): Boolean {
        if (uiPreferences.appTheme.get() == AppTheme.MONET && !uiPreferences.eReaderMode.get()) {
            uiPreferences.appTheme.delete()
        }
        return true
    }
}
