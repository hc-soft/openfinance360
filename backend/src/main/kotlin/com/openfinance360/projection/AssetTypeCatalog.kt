package com.openfinance360.projection

import com.openfinance360.common.args
import org.springframework.jdbc.core.simple.JdbcClient
import java.math.BigDecimal
import java.text.Normalizer
import java.time.LocalDate

/**
 * Asset types offered in every workspace: the usual French supports (regulated livrets, euro funds, ETF, SCPI…)
 * with assumptions in % a year, read as percentiles P10 / P25 / P50 / P75 like the class defaults
 * ([ProjectionDefaults]), and, for regulated savings, the official dated rates.
 *
 * Regulated rates checked on 2026-12-14 (next change on 2027-02-01, announced mid-January): Livret A and LDDS 1.7 %
 * since 2026-08-01, LEP 2.5 % since 2026-02-01, CEL 1.25 % since 2026-08-01. The last dated rate stays open-ended,
 * as the rate applies until the next decree: the long-term values are used only once a dated rate is closed.
 *
 * These are a starting point: each workspace edits, renames or deletes them like any type it created.
 */
object AssetTypeCatalog {
    data class Rate(val from: LocalDate, val pct: Double)

    data class Entry(
        val name: String,
        val classCode: String,
        /** Long-term rate (balances) or yearly price change (market supports), P10 / P25 / P50 / P75, in %. */
        val growth: List<Double>? = null,
        /** Yearly distribution (SCPI), P10 / P25 / P50 / P75, in %. */
        val yield: List<Double>? = null,
        val rates: List<Rate> = emptyList(),
        val comment: String,
        /** Other spellings of the same support: a workspace that has a type named so keeps it and gets no duplicate. */
        val aliases: List<String> = emptyList(),
        /**
         * Tax and social charges withheld on the interest, in %: 0 exempt, 31.4 flat tax, 30 home savings (PEL, CEL),
         * 17.2 life insurance. Null: the workspace rate. Rates since the social security financing act for 2026.
         */
        val tax: Double? = null,
    )

    private fun d(s: String) = LocalDate.parse(s)
    private fun pct(vararg v: Double) = v.toList()

    /** Livret A and LDDS share their rate by law. */
    private val livretARates = listOf(
        Rate(d("2023-02-01"), 3.0), Rate(d("2025-02-01"), 2.4), Rate(d("2025-08-01"), 1.7),
        Rate(d("2026-02-01"), 1.5), Rate(d("2026-08-01"), 1.7),
    )

    val entries: List<Entry> = listOf(
        // Regulated savings: dated official rates, then a long-term rate (inflation-linked formula, about 30-year history).
        Entry(
            "Livret A", "SAVINGS", growth = pct(1.0, 1.25, 1.75, 2.5), rates = livretARates,
            comment = "Taux réglementé, revu le 1er février et le 1er août. Taux net (exonéré d'impôt et de prélèvements sociaux).",
            aliases = listOf("Livret-A", "Livret Bleu"),
            tax = 0.0,
        ),
        Entry(
            "LDDS", "SAVINGS", growth = pct(1.0, 1.25, 1.75, 2.5), rates = livretARates,
            comment = "Livret de développement durable et solidaire : même taux que le Livret A. Taux net (exonéré).",
            aliases = listOf("LDD", "Livret de développement durable", "Livret de développement durable et solidaire"),
            tax = 0.0,
        ),
        Entry(
            "LEP", "SAVINGS", growth = pct(1.5, 2.0, 2.5, 3.5),
            rates = listOf(
                Rate(d("2023-02-01"), 6.1), Rate(d("2023-08-01"), 6.0), Rate(d("2024-02-01"), 5.0), Rate(d("2024-08-01"), 4.0),
                Rate(d("2025-02-01"), 3.5), Rate(d("2025-08-01"), 2.7), Rate(d("2026-02-01"), 2.5),
            ),
            comment = "Livret d'épargne populaire (sous conditions de revenus). Taux réglementé revu en février et en août. Taux net (exonéré).",
            aliases = listOf("Livret d'épargne populaire"),
            tax = 0.0,
        ),
        Entry(
            "Livret Jeune", "SAVINGS", growth = pct(1.5, 2.0, 2.5, 3.0),
            comment = "12-25 ans. Taux libre fixé par la banque, au moins égal au Livret A : saisir le taux de la banque en taux daté. Net (exonéré).",
            tax = 0.0,
        ),
        Entry(
            "CEL", "SAVINGS", growth = pct(0.75, 1.0, 1.25, 1.75), rates = listOf(Rate(d("2026-08-01"), 1.25)),
            comment = "Compte épargne logement : environ 2/3 du taux du Livret A, arrondi au quart de point. Intérêts soumis au prélèvement forfaitaire.",
            aliases = listOf("Compte épargne logement"),
            tax = 30.0,
        ),
        Entry(
            "PEL", "SAVINGS", growth = pct(2.0, 2.0, 2.0, 2.0),
            comment = "Plan épargne logement : taux fixé à l'ouverture pour toute la durée du plan (2 % pour un PEL ouvert en 2026). " +
                "Saisir le taux de sa génération de PEL en taux daté sur l'actif. Intérêts soumis au prélèvement forfaitaire.",
            aliases = listOf("Plan épargne logement"),
            tax = 30.0,
        ),
        Entry(
            "Livret bancaire", "SAVINGS", growth = pct(0.5, 0.75, 1.0, 1.5),
            comment = "Livret fiscalisé (super livret) : taux libre de la banque, souvent bonifié quelques mois. Saisir les taux en taux datés.",
            aliases = listOf("Super livret", "Livret fiscalisé"),
            tax = 31.4,
        ),
        Entry(
            "Compte courant", "CASH", growth = pct(0.0, 0.0, 0.0, 0.0),
            comment = "Dépôts à vue, non rémunérés.", aliases = listOf("Liquidités", "Compte chèques"),
        ),
        Entry(
            "Compte à terme", "TERM_DEPOSIT", growth = pct(1.5, 2.0, 2.5, 3.0),
            comment = "Taux fixé à la souscription pour la durée du placement : le saisir en taux daté sur l'actif.",
            aliases = listOf("CAT", "DAT", "Dépôt à terme"),
            tax = 31.4,
        ),
        // Life insurance.
        Entry(
            "Fonds euros", "EURO_FUND", growth = pct(1.0, 1.5, 2.5, 3.0),
            comment = "Rendement moyen servi en 2025 : 2,6 % (ACPR, France Assureurs), avant prélèvements sociaux. " +
                "Saisir le taux servi chaque année par l'assureur en taux daté.",
            aliases = listOf("Fonds euro", "Fonds en euros", "Fonds général"),
            tax = 17.2,
        ),
        Entry(
            "Unités de compte diversifiées", "FUND", growth = pct(0.5, 2.0, 4.5, 6.5),
            comment = "Fonds ou gestion pilotée mêlant actions et obligations (profil équilibré), frais du contrat déduits.",
            aliases = listOf("Unités de compte", "UC", "Gestion pilotée"),
        ),
        // Equity ETF: annualised return over 20-30 years, dividends reinvested, in euros.
        Entry(
            "ETF MSCI World", "ETF_EQUITY", growth = pct(2.5, 4.0, 7.0, 9.0),
            comment = "Actions des pays développés (environ 1 500 sociétés), dividendes réinvestis, en euros : environ 7 % par an sur 1995-2025.",
            aliases = listOf("ETF World", "MSCI World", "ETF Monde"),
        ),
        Entry(
            "ETF S&P 500", "ETF_EQUITY", growth = pct(2.5, 4.5, 7.5, 10.0),
            comment = "500 grandes sociétés américaines, dividendes réinvestis, en euros (exposé au dollar).",
            aliases = listOf("S&P 500", "ETF SP500", "ETF USA"),
        ),
        Entry(
            "ETF Nasdaq-100", "ETF_EQUITY", growth = pct(0.5, 3.0, 8.0, 11.0),
            comment = "100 grandes sociétés non financières du Nasdaq, très concentré sur la technologie : plus volatil.",
            aliases = listOf("Nasdaq 100", "ETF Nasdaq"),
        ),
        Entry(
            "ETF Europe", "ETF_EQUITY", growth = pct(1.5, 3.0, 6.0, 8.0),
            comment = "Actions européennes (STOXX Europe 600 ou MSCI Europe), dividendes réinvestis.",
            aliases = listOf("ETF Stoxx 600", "ETF MSCI Europe"),
        ),
        Entry(
            "ETF CAC 40", "ETF_EQUITY", growth = pct(1.0, 3.0, 6.0, 8.0),
            comment = "40 grandes sociétés françaises, dividendes réinvestis (CAC 40 GR), éligible au PEA.",
            aliases = listOf("CAC 40"),
        ),
        Entry(
            "ETF Pays émergents", "ETF_EQUITY", growth = pct(0.0, 2.0, 5.5, 8.5),
            comment = "Actions des pays émergents (MSCI Emerging Markets), dividendes réinvestis : rendement espéré plus élevé mais dispersion plus forte.",
            aliases = listOf("ETF Emerging Markets", "ETF Émergents", "ETF EM"),
        ),
        Entry(
            "ETF monétaire euro", "ETF_MONEY_MARKET", growth = pct(1.0, 1.5, 2.0, 3.0),
            comment = "Suit le taux au jour le jour de la BCE (€STR), autour du taux de dépôt de la BCE.",
            aliases = listOf("ETF monétaire", "ETF €STR", "ETF ESTR"),
        ),
        Entry(
            "ETF obligations euro", "BOND", growth = pct(0.0, 1.0, 2.5, 4.0),
            comment = "Obligations d'États et d'entreprises de la zone euro, coupons réinvestis.",
            aliases = listOf("ETF obligataire", "ETF obligations"),
        ),
        Entry(
            "Fonds obligataire daté", "BOND", growth = pct(1.5, 2.5, 3.0, 3.5),
            comment = "Portefeuille d'obligations conservées jusqu'à une échéance : rendement proche du taux actuariel annoncé à la souscription.",
            aliases = listOf("Fonds daté"),
        ),
        Entry(
            "Actions", "STOCK", growth = pct(0.0, 3.0, 7.0, 10.0),
            comment = "Actions en direct (titres vifs), dividendes réinvestis : dispersion plus forte qu'un ETF diversifié.",
            aliases = listOf("Titres vifs", "Actions en direct"),
        ),
        // Real estate.
        Entry(
            "SCPI de rendement", "SCPI", growth = pct(-2.5, -1.0, 0.0, 1.0), yield = pct(3.5, 4.0, 4.5, 5.0),
            comment = "Taux de distribution 4 à 5 % par an sur 2015-2025 (ASPIM), prix des parts à peu près stables sur la période. Revenus fiscalisés.",
            aliases = listOf("SCPI"),
        ),
        Entry(
            "SCPI européenne", "SCPI", growth = pct(-2.5, -1.0, 0.0, 1.0), yield = pct(4.0, 4.5, 5.5, 6.0),
            comment = "SCPI investie hors de France : distribution plus élevée, revenus étrangers souvent moins imposés.",
        ),
        Entry(
            "Immobilier résidentiel", "REAL_ESTATE", growth = pct(-1.0, 0.0, 1.5, 3.0),
            comment = "Valeur d'un logement (résidence principale ou locative), hors loyers.",
            aliases = listOf("Résidence principale", "Immobilier"),
        ),
        // Others.
        Entry(
            "Épargne salariale (PEE / PERCO)", "EMPLOYEE_SAVINGS", growth = pct(0.5, 2.0, 4.5, 6.5),
            comment = "Fonds communs de placement d'entreprise, profil équilibré : adapter selon le fonds choisi.",
            aliases = listOf("PEE", "PERCO", "PERCOL", "Épargne salariale"),
        ),
        Entry(
            "Or", "PRECIOUS_METALS", growth = pct(0.0, 2.0, 5.0, 7.0),
            comment = "Or physique ou ETC or, en euros : pas de revenu, rôle de diversification.",
            aliases = listOf("Or physique", "ETC Or", "Gold"),
        ),
        Entry(
            "Bitcoin", "CRYPTO", growth = pct(-10.0, 0.0, 5.0, 15.0),
            comment = "Très volatil : la perte totale reste possible. Hypothèses prudentes à adapter.",
            aliases = listOf("BTC"),
        ),
    )

    /** Lower case, accents and every non letter or digit removed: "Livret-A" and "livret a" are the same type. */
    fun key(name: String): String =
        Normalizer.normalize(name, Normalizer.Form.NFD).replace(Regex("\\p{M}"), "").lowercase().replace(Regex("[^a-z0-9]"), "")

    private fun frac(v: Double?) = v?.let { BigDecimal.valueOf(it).movePointLeft(2) }

    /**
     * Gives the types of [workspaceId] named like a catalog entry its tax rate, unless they have one already.
     * Apart from [seed], which also runs in a migration older than the column.
     */
    fun applyTaxRates(jdbc: JdbcClient, workspaceId: Long) {
        val rates = entries.filter { it.tax != null }.flatMap { e -> (listOf(e.name) + e.aliases).map { key(it) to frac(e.tax) } }.toMap()
        jdbc.sql("select asset_type_id, name from asset_type where workspace_id = ? and social_charges_rate is null")
            .param(workspaceId).query { rs, _ -> rs.getLong(1) to rs.getString(2) }.list()
            .forEach { (id, name) ->
                rates[key(name!!)]?.let { jdbc.sql("update asset_type set social_charges_rate = ? where asset_type_id = ?").args(it, id).update() }
            }
    }

    /**
     * Adds to [workspaceId] the catalog types it does not have yet, by name or alias; an existing type, its values
     * and its assets are left as they are. Returns the names added.
     */
    fun seed(jdbc: JdbcClient, workspaceId: Long, actor: String): List<String> {
        val existing = jdbc.sql("select name from asset_type where workspace_id = ?").param(workspaceId)
            .query(String::class.java).list().map { key(it!!) }.toSet()
        val classes = jdbc.sql(
            """select c.code, c.list_value_id from list_value c join list_type t on t.list_type_id = c.list_type_id
               where t.code = 'ASSET_CLASS' and c.workspace_id = ?""",
        ).param(workspaceId).query { rs, _ -> rs.getString(1) to rs.getLong(2) }.list().toMap()
        val added = mutableListOf<String>()
        for (e in entries) {
            if ((listOf(e.name) + e.aliases).any { key(it) in existing }) continue
            val classId = classes[e.classCode] ?: continue
            val g = e.growth.orEmpty()
            val y = e.yield.orEmpty()
            val id = jdbc.sql(
                """insert into asset_type (workspace_id, name, asset_class_id,
                     growth_pessimistic, growth_prudent, growth_central, growth_optimistic,
                     yield_pessimistic, yield_prudent, yield_central, yield_optimistic, comment, created_by, updated_by)
                   values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) returning asset_type_id""",
            ).args(
                workspaceId, e.name, classId,
                frac(g.getOrNull(0)), frac(g.getOrNull(1)), frac(g.getOrNull(2)), frac(g.getOrNull(3)),
                frac(y.getOrNull(0)), frac(y.getOrNull(1)), frac(y.getOrNull(2)), frac(y.getOrNull(3)),
                e.comment, actor, actor,
            ).query(Long::class.java).single()
            for (r in e.rates) {
                jdbc.sql(
                    """insert into asset_type_rate (workspace_id, asset_type_id, annual_rate, effective_date, created_by, updated_by)
                       values (?, ?, ?, ?, ?, ?)""",
                ).args(workspaceId, id, frac(r.pct), r.from, actor, actor).update()
            }
            added += e.name
        }
        return added
    }
}
