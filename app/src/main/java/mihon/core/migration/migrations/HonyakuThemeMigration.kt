package mihon.core.migration.migrations

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoSet
import dev.zacsweers.metro.Inject
import eu.kanade.domain.ui.UiPreferences
import eu.kanade.domain.ui.model.AppTheme
import mihon.core.migration.Migration
import mihon.core.migration.MigrationContext

/** Moves installs still on Mihon's own default colours to the Honyaku theme; any other picked theme stays. */
@Inject
@ContributesIntoSet(AppScope::class)
class HonyakuThemeMigration(
    private val uiPreferences: UiPreferences,
) : Migration {
    override val version: Float = 69f

    override suspend fun invoke(migrationContext: MigrationContext): Boolean {
        val theme = uiPreferences.appTheme
        if (theme.get() == AppTheme.DEFAULT || theme.get() == AppTheme.MONET) {
            theme.set(AppTheme.HONYAKU)
        }
        return true
    }
}
