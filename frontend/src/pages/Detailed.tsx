import { useState } from 'react'
import { useTranslation } from 'react-i18next'
import { useGet } from '../api/hooks'
import { PERIODS, type Asset, type DetailedDashboard } from '../api/types'
import { ExpandChart, StackedChart } from '../components/Charts'
import { PeriodBar, usePeriodLabel } from '../components/Layout'
import { ErrorBox, Loading, MultiSelect } from '../components/Ui'
import { scopeQuery, useApp } from '../lib/app'
import { CategoryFilter } from './Dashboard'
import { tone } from '../lib/format'

export default function Detailed() {
  const app = useApp()
  const { t } = useTranslation()
  const period = usePeriodLabel()
  const [assets, setAssets] = useState<number[]>([])
  const [families, setFamilies] = useState<number[]>([])
  const [tags, setTags] = useState<number[]>([])
  const assetList = useGet<Asset[]>('/assets')
  const q = useGet<DetailedDashboard>(`/dashboard/detailed?${scopeQuery(app, { assets, families, tags })}`)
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
          <CategoryFilter value={tags} onChange={setTags} />
        </PeriodBar>
      </header>
      <ErrorBox error={q.error} />
      {!d ? <Loading /> : (
        <>
          <section className="card">
            <div className="card-head">
              <h2>{t('dash.valueByFamily')}</h2>
              <div className="card-tools">
                <span className="small muted">{period}</span>
                <ExpandChart title={`${t('dash.valueByFamily')} · ${period}`}>
                  {(h) => <StackedChart series={d.valueByFamily} labelOf={(k) => app.label(app.byCode('FAMILY', k)) || k} height={h} />}
                </ExpandChart>
              </div>
            </div>
            <StackedChart series={d.valueByFamily} labelOf={(k) => app.label(app.byCode('FAMILY', k)) || k} />
          </section>
          <section className="card flush">
            <table className="data num" style={{ minWidth: 1200 }}>
              <thead>
                <tr>
                  <th>{t('positions.support')}</th><th>{t('dash.value')}</th><th>{t('dash.weight')}</th><th>{t('dash.netDeposits')}</th>
                  {PERIODS.map((p) => <th key={p}>{t(`period.${p}`)}</th>)}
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
                    {PERIODS.map((p) => <td key={p} className={tone(r.gains[p]?.gain)}>{app.fmt.signedMoney(r.gains[p]?.gain)}</td>)}
                    <td className={tone(r.totalGain)}>{app.fmt.signedMoney(r.totalGain)}</td>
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
