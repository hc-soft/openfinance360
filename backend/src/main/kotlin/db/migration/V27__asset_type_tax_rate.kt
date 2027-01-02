package db.migration

import com.openfinance360.projection.AssetTypeCatalog
import org.flywaydb.core.api.migration.BaseJavaMigration
import org.flywaydb.core.api.migration.Context
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.datasource.SingleConnectionDataSource

/**
 * Tax and social charges rate per asset type, for the supports that have no rate of their own: livrets, home savings,
 * term deposits and euro funds get their French rate. Rates set on an asset are left as they are.
 */
@Suppress("ClassName")
class V27__asset_type_tax_rate : BaseJavaMigration() {
    override fun migrate(context: Context) {
        val jdbc = JdbcClient.create(SingleConnectionDataSource(context.connection, true))
        jdbc.sql(
            """alter table asset_type add column social_charges_rate numeric(9,6)
               check (social_charges_rate is null or (social_charges_rate >= 0 and social_charges_rate <= 1))""",
        ).update()
        val workspaces = jdbc.sql("select workspace_id from workspace order by workspace_id").query(Long::class.java).list()
        for (ws in workspaces) AssetTypeCatalog.applyTaxRates(jdbc, ws!!)
    }
}
