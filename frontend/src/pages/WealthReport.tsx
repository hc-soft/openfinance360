import { useState } from 'react'
import { useTranslation } from 'react-i18next'
import { useGet } from '../api/hooks'
import type { Report, ReportSection, WealthView } from '../api/types'
import { Button } from '../components/Button'
import { useCategories } from '../components/Forms'
import { PrivacyToggle } from '../components/Layout'
import { ErrorBox, Loading } from '../components/Ui'
import { WEALTH_VIEWS } from '../components/Widgets'
import { useApp } from '../lib/app'
import { tone } from '../lib/format'
import { changePct, reportRows, sheetRows, type ReportRow } from '../lib/report'
import { download, toCsv, toXlsx } from '../lib/sheet'
import { CategoryFilter, SelectionFilter } from './Dashboard'

const iso = (d: Date) => `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`

/** The last full year, and the current one so far (its value at the end of 31 December is the starting point). */
export function reportPeriods(today: Date) {
  const y = today.getFullYear()
  return {
    lastYear: { from: `${y - 2}-12-31`, to: `${y - 1}-12-31` },
    thisYear: { from: `${y - 1}-12-31`, to: iso(today) },
  }
}

function useStored(key: string, fallback: string): [string, (v: string) => void] {
  const [value, set] = useState(() => localStorage.getItem(key) ?? fallback)
  return [value, (v) => { localStorage.setItem(key, v); set(v) }]
}

export default function WealthReport() {
  const app = useApp()
  const { t } = useTranslation()
  const periods = reportPeriods(new Date())
  // In January, the year just ended is what one wants to see.
  const first = new Date().getMonth() === 0 ? periods.lastYear : periods.thisYear
  const [from, setFrom] = useState(first.from)
  const [to, setTo] = useState(first.to)
  const [storedView, setView] = useStored('of360.report.view', 'NET')
  const [storedGroup, setGroup] = useStored('of360.report.group', 'account')
  const [detail, setDetail] = useStored('of360.report.detail', '0')
  const [accounts, setAccounts] = useState<number[]>([])
  const [positions, setPositions] = useState<number[]>([])
  const [tags, setTags] = useState<number[]>([])
  const categories = useCategories()

  const view = (WEALTH_VIEWS as string[]).includes(storedView) ? (storedView as WealthView) : 'NET'
  const groups = [
    { id: 'account', label: t('report.byAccount') },
    { id: 'class', label: t('report.byClass') },
    ...categories.map((c) => ({ id: `category:${c.dimension.listValueId}`, label: app.label(c.dimension) })),
  ]
  const group = groups.some((g) => g.id === storedGroup) ? storedGroup : 'account'

  const params = new URLSearchParams({ from, to, view, group })
  if (accounts.length) params.set('accounts', accounts.join(','))
  if (positions.length) params.set('positions', positions.join(','))
  if (tags.length) params.set('tags', tags.join(','))
  const valid = from !== '' && to !== '' && from < to
  const q = useGet<Report>(valid ? `/reports/wealth?${params}` : null)
  const r = valid ? q.data : undefined

  const name = (s: ReportSection) => {
    if (group === 'account') return s.name ?? ''
    if (s.id == null) return t('report.unclassified')
    return app.label(s.id)
  }
  const rows = r ? reportRows(r, {
    section: name, cards: t('report.cards'), financial: t('report.financialTotal'), properties: t('report.properties'), loans: t('report.loans'),
    total: t(`report.total.${r.view}`),
  }, detail === '1', group === 'account') : []
  const withFees = rows.some((row) => Math.abs(row.fees ?? 0) >= 0.005)
  const money = (v: number | undefined, signed = false) => {
    if (v == null) return '—'
    // What rounds to nothing shows neither a sign nor a colour.
    if (Math.abs(v) < 0.5) v = 0
    return signed ? app.fmt.signedMoney(v, r?.currency, 0, false) : app.fmt.money(v, r?.currency)
  }
  const shade = (v: number | undefined) => (v == null || Math.abs(v) < 0.5 ? '' : tone(v))
  const headers = r ? [
    app.fmt.date(r.from, 'short'), app.fmt.date(r.to, 'short'), t('report.change'), t('report.changePct'), t('report.flows'), t('report.income'), t('report.capital'),
    ...(withFees ? [t('report.fees')] : []), t('report.return'),
  ] : []

  const fileName = r ? `${t('report.fileName')}_${r.from}_${r.to}` : ''
  const exported = () => sheetRows(rows, [t('report.section'), t('report.detail'), ...headers], withFees)
  const csv = () => download(`${fileName}.csv`, toCsv(exported(), app.lang), 'text/csv;charset=utf-8')
  const xlsx = () => download(
    `${fileName}.xlsx`, toXlsx(exported(), t('report.title'), [28, 36, ...headers.map(() => 16)]),
    'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet',
  )
  const print = () => {
    // The page title is the file name proposed for the PDF.
    const title = document.title
    document.title = fileName
    window.addEventListener('afterprint', () => { document.title = title }, { once: true })
    window.print()
  }

  const cells = (row: ReportRow) => {
    const change = row.to - row.from
    const pct = changePct(row)
    return (
      <>
        <td className="num">{money(row.from)}</td>
        <td className="num">{money(row.to)}</td>
        <td className={`num ${shade(change)}`}>{money(change, true)}</td>
        <td className={`num ${shade(change)}`}>{app.fmt.pct(pct)}</td>
        <td className="num">{money(row.flows, true)}</td>
        <td className={`num ${shade(row.income)}`}>{money(row.income, true)}</td>
        <td className={`num ${shade(row.capital)}`}>{money(row.capital, true)}</td>
        {withFees && <td className={`num ${shade(row.fees)}`}>{money(row.fees, true)}</td>}
        <td className={`num ${tone(row.pct)}`}>{app.fmt.pct(row.pct)}</td>
      </>
    )
  }

  return (
    <>
      <header className="page-head">
        <div>
          <h1>{t('report.title')}</h1>
          {r && <p className="muted report-dates">{t('report.subtitle', { from: app.fmt.date(r.from, 'long'), to: app.fmt.date(r.to, 'long') })}
            {r.view !== 'FINANCIAL' && ` · ${t(`dash.views.${r.view}`)}`}</p>}
        </div>
        <div className="toolbar no-print">
          <Button type="button" icon="download" onClick={print} disabled={!r}>{t('report.pdf')}</Button>
          <Button type="button" icon="download" onClick={xlsx} disabled={!r}>{t('report.excel')}</Button>
          <Button type="button" icon="download" onClick={csv} disabled={!r}>CSV</Button>
          <PrivacyToggle />
        </div>
      </header>

      <div className="card report-options no-print">
        <label>{t('report.from')}<input type="date" value={from} max={to} onChange={(e) => setFrom(e.target.value)} /></label>
        <label>{t('report.to')}<input type="date" value={to} min={from} max={iso(new Date())} onChange={(e) => setTo(e.target.value)} /></label>
        <div role="group" className="segmented" aria-label={t('report.periods')}>
          {(['lastYear', 'thisYear'] as const).map((p) => (
            <button key={p} type="button" aria-pressed={from === periods[p].from && to === periods[p].to} onClick={() => { setFrom(periods[p].from); setTo(periods[p].to) }}>{t(`report.${p}`)}</button>
          ))}
        </div>
        {r?.realEstateAvailable && (
          <div role="group" className="segmented" aria-label={t('dash.view')}>
            {WEALTH_VIEWS.map((v) => (
              <button key={v} type="button" aria-pressed={r.view === v} disabled={!r.realEstateIncluded && v !== 'FINANCIAL'} onClick={() => setView(v)}>{t(`dash.views.${v}`)}</button>
            ))}
          </div>
        )}
        <label>{t('report.group')}<select value={group} onChange={(e) => setGroup(e.target.value)}>
          {groups.map((g) => <option key={g.id} value={g.id}>{g.label}</option>)}
        </select></label>
        <label className="check"><input type="checkbox" checked={detail === '1'} onChange={(e) => setDetail(e.target.checked ? '1' : '0')} />{t('report.showDetail')}</label>
        <SelectionFilter accounts={accounts} positions={positions} onChange={(a, p) => { setAccounts(a); setPositions(p) }} />
        <CategoryFilter value={tags} onChange={setTags} />
      </div>

      <ErrorBox error={q.error} />
      {!valid ? <div className="card empty">{t('report.badDates')}</div> : q.error ? null : !r ? <Loading /> : (
        <>
          {r.pendingRecompute > 0 && <div className="alert">{t('dash.recomputing')}</div>}
          {r.otherCurrencies.length > 0 && <div className="alert warn">{t('dash.otherCurrencies', { list: r.otherCurrencies.join(', ') })}</div>}
          {r.realEstateAvailable && !r.realEstateIncluded && <p className="small muted">{t('dash.viewFiltered')}</p>}
          <section className="card report-card">
            <div className="table-scroll">
              <table className="data report">
                <thead>
                  <tr>
                    <th>{groups.find((g) => g.id === group)?.label}</th>
                    {headers.map((h) => <th key={h}>{h}</th>)}
                  </tr>
                </thead>
                <tbody>
                  {rows.map((row, i) => (
                    <tr key={i} className={row.kind}>
                      <td className="name">{row.kind === 'line' ? row.detail : row.label}</td>
                      {cells(row)}
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          </section>
          <p className="small muted">{t('report.notes')}</p>
        </>
      )}
    </>
  )
}
