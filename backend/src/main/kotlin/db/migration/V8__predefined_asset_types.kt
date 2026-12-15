package db.migration

import com.openfinance360.projection.AssetTypeCatalog
import org.flywaydb.core.api.migration.BaseJavaMigration
import org.flywaydb.core.api.migration.Context
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.datasource.SingleConnectionDataSource

/**
 * Adds the predefined asset types (Livret A, LDDS, LEP, fonds euros, ETF MSCI World…) to every existing workspace.
 * A workspace that already has a type with the same name or an alias (e.g. "LIVRET-A", "LDD") keeps it untouched.
 * New workspaces get the same types when they are created.
 */
@Suppress("ClassName")
class V8__predefined_asset_types : BaseJavaMigration() {
    override fun migrate(context: Context) {
        val jdbc = JdbcClient.create(SingleConnectionDataSource(context.connection, true))
        val workspaces = jdbc.sql("select workspace_id from workspace order by workspace_id").query(Long::class.java).list()
        for (ws in workspaces) AssetTypeCatalog.seed(jdbc, ws!!, "system")
    }
}
