package com.openfinance360.email

import com.openfinance360.admin.ServerParameters
import com.openfinance360.common.BadRequestException
import com.openfinance360.common.Crypto
import com.openfinance360.dashboard.DashboardService
import com.openfinance360.dashboard.Scope
import com.openfinance360.dashboard.Summary
import com.openfinance360.account.AccountService
import com.openfinance360.history.HistoryService
import com.openfinance360.security.CurrentUser
import com.openfinance360.security.Ws
import com.openfinance360.workspace.MemberService
import com.openfinance360.workspace.UserRepository
import com.openfinance360.workspace.WorkspaceService
import org.slf4j.LoggerFactory
import org.springframework.boot.mail.autoconfigure.MailProperties
import org.springframework.mail.javamail.JavaMailSenderImpl
import org.springframework.mail.javamail.MimeMessageHelper
import org.springframework.stereotype.Service
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.NumberFormat
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.temporal.TemporalAdjusters
import java.util.Currency
import java.util.Locale

/** Summary e-mail (weekly by default). Each recipient only sees the accounts they can see. */
@Service
class EmailJob(
    private val settings: EmailSettingsService,
    private val workspaces: WorkspaceService,
    private val members: MemberService,
    private val users: UserRepository,
    private val dashboards: DashboardService,
    private val accounts: AccountService,
    private val history: HistoryService,
    private val params: ServerParameters,
    private val crypto: Crypto,
    private val mailProperties: MailProperties,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /** Last scheduled date on or before [today]. */
    fun lastScheduled(s: EmailSettings, today: LocalDate): LocalDate = if (s.frequency == "MONTHLY") {
        val thisMonth = today.withDayOfMonth(s.dayOfMonth)
        if (thisMonth.isAfter(today)) thisMonth.minusMonths(1) else thisMonth
    } else today.with(TemporalAdjusters.previousOrSame(java.time.DayOfWeek.of(s.dayOfWeek)))

    /** Sends every due e-mail; a day missed while the server was down is sent on the next run. */
    fun sendDue() {
        for (w in workspaces.all()) {
            val s = settings.get(w.workspaceId)
            if (!s.enabled) continue
            val today = history.today(w.workspaceId)
            val due = lastScheduled(s, today)
            if (s.lastSentOn != null && !s.lastSentOn.isBefore(due)) continue
            runCatching { send(w.workspaceId, force = false) }.onFailure { log.error("E-mail for workspace {} failed", w.workspaceId, it) }
        }
    }

    fun send(workspaceId: Long, force: Boolean): Int {
        val s = settings.get(workspaceId)
        if (!force && !s.enabled) return 0
        val sender = sender(workspaceId, s) ?: throw BadRequestException("smtp_missing", "No SMTP server configured")
        val from = s.smtpFrom ?: params.get("smtp.from") ?: sender.username ?: "openfinance360@localhost"
        val memberList = members.list(workspaceId).filter { it.active }
        var sent = 0
        for (m in memberList.filter { it.userId in s.recipientUserIds }) {
            val user = users.findById(m.userId) ?: continue
            val ws = Ws(workspaceId, CurrentUser(user.userId, user.email, false), m.role)
            val locale = Locale.forLanguageTag(user.locale ?: workspaces.get(workspaceId).defaultLocale)
            val html = render(ws, locale, workspaces.get(workspaceId).name)
            val msg = sender.createMimeMessage()
            MimeMessageHelper(msg, false, "UTF-8").apply {
                setFrom(from); setTo(user.email)
                setSubject(EmailText.of(locale)["subject"]!!.format(workspaces.get(workspaceId).name))
                setText(html, true)
            }
            sender.send(msg)
            sent++
        }
        settings.markSent(workspaceId, history.today(workspaceId))
        return sent
    }

    private fun sender(workspaceId: Long, s: EmailSettings): JavaMailSenderImpl? {
        val impl = JavaMailSenderImpl()
        when {
            !s.smtpHost.isNullOrBlank() -> {
                impl.host = s.smtpHost; impl.port = s.smtpPort ?: 587
                impl.username = s.smtpUsername; impl.password = settings.password(workspaceId)
                impl.javaMailProperties["mail.smtp.starttls.enable"] = s.smtpStarttls.toString()
            }
            !params.get("smtp.host").isNullOrBlank() -> {
                impl.host = params.get("smtp.host"); impl.port = params.get("smtp.port")?.toIntOrNull() ?: 587
                impl.username = params.get("smtp.username")
                impl.password = params.get("smtp.password")?.let { runCatching { crypto.decrypt(it) }.getOrNull() }
                impl.javaMailProperties["mail.smtp.starttls.enable"] = (params.get("smtp.starttls") ?: "true")
            }
            !mailProperties.host.isNullOrBlank() -> {
                impl.host = mailProperties.host; impl.port = mailProperties.port ?: 587
                impl.username = mailProperties.username; impl.password = mailProperties.password
                impl.javaMailProperties["mail.smtp.starttls.enable"] = "true"
            }
            else -> return null
        }
        impl.javaMailProperties["mail.smtp.auth"] = (!impl.username.isNullOrBlank()).toString()
        return impl
    }

    fun render(ws: Ws, locale: Locale, workspaceName: String): String {
        val t = EmailText.of(locale)
        val summary = dashboards.summary(ws, Scope(period = "1W"))
        val money = NumberFormat.getCurrencyInstance(locale).apply {
            currency = Currency.getInstance(summary.currency); maximumFractionDigits = 0
        }
        val pct = NumberFormat.getPercentInstance(locale).apply { minimumFractionDigits = 2; maximumFractionDigits = 2 }
        fun signed(v: BigDecimal) = (if (v.signum() > 0) "▲ +" else if (v.signum() < 0) "▼ −" else "") + money.format(v.abs())
        fun color(v: BigDecimal) = if (v.signum() < 0) "#B4410F" else "#13724A"
        val gains = listOf("1D", "1W", "1M", "YTD").joinToString("") { code ->
            val g = summary.gainsByPeriod[code]!!.gain
            "<td style='padding:8px 12px;border-top:1px solid #E4E4DF'><div style='color:#5E636B;font-size:12px'>${t["p$code"]}</div>" +
                "<div style='color:${color(g)};font-weight:600'>${signed(g)}</div></td>"
        }
        val rows = accounts.list(ws).filter { !it.closed && it.currency == summary.currency }.joinToString("") { a ->
            val s: Summary = dashboards.summary(ws, Scope(accountIds = setOf(a.accountId), currency = a.currency, period = "1W"))
            "<tr><td style='padding:6px 0;border-top:1px solid #F0F0EC'>${esc(a.name)}</td>" +
                "<td style='padding:6px 0;border-top:1px solid #F0F0EC;text-align:right'>${money.format(s.value)}</td>" +
                "<td style='padding:6px 0;border-top:1px solid #F0F0EC;text-align:right;color:${color(s.totalGain)}'>${signed(s.totalGain)}</td></tr>"
        }
        val warnings = if (summary.priceWarnings.isEmpty()) "" else
            "<p style='color:#B4410F'>${t["priceFailed"]}: ${summary.priceWarnings.joinToString(", ") { esc(it) }}</p>"
        val date = summary.asOf.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.LONG).withLocale(locale))
        return """<!doctype html><html><body style="margin:0;background:#F6F6F3;font-family:Inter,Segoe UI,Arial,sans-serif;color:#15171A">
<div style="max-width:620px;margin:0 auto;padding:28px 20px">
<p style="margin:0;font-size:17px;color:#0B2545">Open<b>Finance</b><b style="color:#1D5FD8">360</b></p>
<p style="margin:4px 0 20px;color:#5E636B;font-size:13px">${esc(workspaceName)} · $date</p>
<div style="background:#fff;border:1px solid #E4E4DF;border-radius:12px;padding:20px 22px">
<div style="color:#5E636B;font-size:13px">${t["value"]}</div>
<div style="font-size:30px;font-weight:600">${money.format(summary.value)}</div>
<p style="margin:10px 0 0;font-size:14px">${t["deposits"]}: ${money.format(summary.netDeposits)} · ${t["gain"]}:
<span style="color:${color(summary.totalGain)}">${signed(summary.totalGain)}${summary.totalGainPct?.let { " (" + pct.format(it) + ")" } ?: ""}</span></p>
</div>
<table style="width:100%;margin-top:16px;background:#fff;border:1px solid #E4E4DF;border-radius:12px;border-collapse:separate"><tr>$gains</tr></table>
<div style="background:#fff;border:1px solid #E4E4DF;border-radius:12px;padding:16px 22px;margin-top:16px">
<table style="width:100%;border-collapse:collapse;font-size:14px"><tr><th style="text-align:left;font-weight:600">${t["accounts"]}</th><th style="text-align:right;font-weight:600">${t["value"]}</th><th style="text-align:right;font-weight:600">${t["gain"]}</th></tr>$rows</table>
</div>
<p style="font-size:14px">${t["interest"]}: <b>${money.format(summary.estimatedInterestNet.setScale(0, RoundingMode.HALF_EVEN))}</b> ${t["net"]}
<span style="color:#5E636B">(${t["gross"]}: ${money.format(summary.estimatedInterest)})</span></p>
$warnings
${if (summary.otherCurrencies.isNotEmpty()) "<p style='color:#5E636B;font-size:12px'>${t["otherCurrencies"]}: ${summary.otherCurrencies.joinToString(", ")}</p>" else ""}
</div></body></html>"""
    }

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
}

object EmailText {
    private val texts = mapOf(
        "en" to mapOf("subject" to "%s: your weekly summary", "value" to "Total value", "deposits" to "Net deposits", "gain" to "Gain",
            "accounts" to "Accounts", "interest" to "Estimated interest", "net" to "net of social charges and tax", "gross" to "gross", "priceFailed" to "Price update failed",
            "p1D" to "1 day", "p1W" to "1 week", "p1M" to "1 month", "pYTD" to "Year to date", "otherCurrencies" to "Not included (other currencies)"),
        "fr" to mapOf("subject" to "%s : votre synthèse", "value" to "Valeur totale", "deposits" to "Versements nets", "gain" to "Gain",
            "accounts" to "Comptes", "interest" to "Intérêts estimés", "net" to "nets de prélèvements et d'impôt", "gross" to "brut", "priceFailed" to "Échec de mise à jour des cours",
            "p1D" to "1 jour", "p1W" to "1 semaine", "p1M" to "1 mois", "pYTD" to "Depuis le 1er janvier", "otherCurrencies" to "Non inclus (autres devises)"),
        "es" to mapOf("subject" to "%s: su resumen", "value" to "Valor total", "deposits" to "Aportaciones netas", "gain" to "Ganancia",
            "accounts" to "Cuentas", "interest" to "Intereses estimados", "net" to "netos de cargas sociales e impuestos", "gross" to "bruto", "priceFailed" to "Error al actualizar precios",
            "p1D" to "1 día", "p1W" to "1 semana", "p1M" to "1 mes", "pYTD" to "En lo que va de año", "otherCurrencies" to "No incluido (otras divisas)"),
        "de" to mapOf("subject" to "%s: Ihre Zusammenfassung", "value" to "Gesamtwert", "deposits" to "Nettoeinzahlungen", "gain" to "Gewinn",
            "accounts" to "Konten", "interest" to "Geschätzte Zinsen", "net" to "nach Sozialabgaben und Steuern", "gross" to "brutto", "priceFailed" to "Kursaktualisierung fehlgeschlagen",
            "p1D" to "1 Tag", "p1W" to "1 Woche", "p1M" to "1 Monat", "pYTD" to "Seit Jahresbeginn", "otherCurrencies" to "Nicht enthalten (andere Währungen)"),
    )

    fun of(locale: Locale): Map<String, String> = texts[locale.language] ?: texts.getValue("en")
}
