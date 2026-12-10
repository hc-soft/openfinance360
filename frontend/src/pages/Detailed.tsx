import { useState } from 'react'
import { useTranslation } from 'react-i18next'
import { useGet } from '../api/hooks'
import { PERIODS, type Asset, type DetailedDashboard, type PeriodCode } from '../api/types'
import { StackedChart } from '../components/Charts'
import { PeriodBar, usePeriodLabel } from '../components/Layout'
import { ErrorBox, Loading, MultiSelect } from '../components/Ui'
import { scopeQuery, useApp } from '../lib/app'
import { tone } from '../lib/format'

/** Periods shown in the per-asset table ("ALL" duplicates the total gain column). */
const TABLE_PERIODS = PERIODS.filter((p) => p !== 'ALL')
/** Shown only when the table has room for them (see .perf-table in styles.css). */
const SECONDARY: PeriodCode[] = ['1W', 'YTD', '3Y', '10Y']
const periodClass = (p: PeriodCode) => (SECONDARY.includes(p) ? 'period opt' : 'period')

export default function Detailed() {
  const app = useApp()
  const { t } = useTranslation()
  const period = usePeriodLabel()
  const [assets, setAssets] = useState<number[]>([])
  const [families, setFamilies] = useState<number[]>([])
  const assetList = useGet<Asset[]>('/assets')
  const q = useGet<DetailedDashboard>(`/dashboard/detailed?${scopeQuery(app, { assets, families })}`)
  const famOpts = (app.lists.FAMILY ?? []).map((f) => ({ id: -f.listValueId, label: app.label(f), group: t('filter.families') }))
  const assetOpts = (assetList.data ?? []).filter((a) => a.positionCount > 0).map((a) => ({ id: a.assetId, label: a.name, group: t('filter.assets') }))
  const sel = assets.length + families.length
  const d = q.data
  return (
    <>
      <header className="page-head">
        <h1>{t('dash.detailedTitle')}</h1>
        <PeriodBar>
          <MultiSelect label={sel ? t('filter.nAccounts', { count: sel }) : t('filter.allAssets')} options={[...famOpts, ...assetOpts]}
            value={[...families.map((f) => -f), ...assets]}
            onChange={(v) => { setFamilies(v.filter((x) => x < 0).map((x) => -x)); setAssets(v.filter((x) => x > 0)) }} />
        </PeriodBar>
      </header>
      <ErrorBox error={q.error} />
      {!d ? <Loading /> : (
        <>
          <section className="card">
            <div className="card-head"><h2>{t('dash.valueByFamily')}</h2><span className="small muted">{period}</span></div>
            <StackedChart series={d.valueByFamily} labelOf={(k) => app.label(app.byCode('FAMILY', k)) || k} />
          </section>
          <section className="card flush perf-wrap">
            <table className="data num perf-table">
              <thead>
                <tr>
                  <th>{t('positions.support')}</th><th>{t('dash.value')}</th><th>{t('dash.weight')}</th><th>{t('dash.netDeposits')}</th>
                  {TABLE_PERIODS.map((p) => <th key={p} className={periodClass(p)} title={t(`period.long.${p}`)}>{t(`period.${p}`)}</th>)}
                  <th>{t('dash.totalGain')}</th><th>{t('dash.perf')}</th>
                </tr>
              </thead>
              <tbody>
                {d.assets.map((r) => (
                  <tr key={r.assetId}>
                    <td className="name">{r.assetName}<span className="sub">{r.assetCode}{r.familyId ? ` · ${app.label(r.familyId)}` : ''}</span></td>
                    <td style={{ fontWeight: 500 }}>{app.fmt.money(r.value)}</td>
                    <td className="muted">{app.fmt.pct(r.weight, false)}</td>
                    <td className="muted">{app.fmt.money(r.netDeposits)}</td>
                    {TABLE_PERIODS.map((p) => {
                      const g = r.gains[p]
                      return (
                        <td key={p} className={`${periodClass(p)} ${tone(g?.gain)}`}>
                          {app.fmt.signedMoney(g?.gain, undefined, false)}
                          <span className="pct">{app.fmt.pct(g?.pct)}</span>
                        </td>
                      )
                    })}
                    <td className={tone(r.totalGain)}>{app.fmt.signedMoney(r.totalGain, undefined, false)}</td>
                    <td className={tone(r.twr)}>{app.fmt.pct(r.twr)}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </section>
        </>
      )}
    </>
  )
}
