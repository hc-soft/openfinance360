import { useQueries } from '@tanstack/react-query'
import { useTranslation } from 'react-i18next'
import { api, currentWorkspace } from '../api/client'
import { useGet } from '../api/hooks'
import type { AccountWithFigures, Position, PositionDetail } from '../api/types'
import { useApp } from '../lib/app'
import { num, OP_DIGITS } from '../lib/format'
import { editLine, spreadLines, spreadTotal, type Holding, type Spread, type SpreadLine } from '../lib/spread'
import { AmountInput } from './AmountInput'
import { Button } from './Button'
import { Field } from './Ui'

export const emptySpread: Spread = { source: 'total', total: '', rate: '', edits: {} }

/** Lines to record, once every holding's value at the date is known; null while loading. */
export function useSpread(positions: Position[], accountId: number | undefined, date: string, spread: Spread | null) {
  const held = spread && date ? positions.filter((p) => p.accountId === accountId && !p.closed) : []
  const details = useQueries({
    queries: held.map((p) => {
      const path = `/positions/${p.positionId}?asOf=${date}`
      return { queryKey: [currentWorkspace(), path], queryFn: () => api<PositionDetail>('GET', path) }
    }),
  })
  const account = useGet<AccountWithFigures>(spread && accountId ? `/accounts/${accountId}` : null).data?.account
  const contractRate = account?.managementFeeRate == null ? '' : String(+(num(account.managementFeeRate) * 100).toFixed(4))
  const ready = held.length > 0 && details.every((d) => d.data)
  const holdings: Holding[] = !ready ? [] : held.map((p, i) => {
    const s = details[i].data!.summary
    return { positionId: p.positionId, market: p.valuationMode === 'MARKET_PRICE', value: num(s.value), price: s.price == null ? null : num(s.price) }
  })
  const state = spread && { ...spread, rate: spread.rate || contractRate }
  const lines = ready && state ? spreadLines(holdings, state) : null
  return { held, holdings, state, lines, error: details.find((d) => d.error)?.error ?? null }
}

/** The holdings of an account with what each one pays: amount, and units removed. */
export function FeeSpread({ data, onChange }: { data: ReturnType<typeof useSpread>; onChange: (s: Spread) => void }) {
  const app = useApp()
  const { t } = useTranslation()
  const { held, holdings, state, lines } = data
  if (!state || !lines) return <p className="small muted" aria-busy="true">{t('app.loading')}</p>
  const currency = held[0].currency
  // Amounts typed before are dropped: the total or the rate computes them again.
  const recompute = (source: 'total' | 'rate', total: string) => onChange({
    ...state, source, total,
    edits: Object.fromEntries(Object.entries(state.edits).map(([id, e]) => [id, { on: e.on, price: e.price }])),
  })
  const type = (l: SpreadLine, field: 'amount' | 'quantity' | 'price', v: string) => onChange(editLine(state, lines, l.positionId, field, v))
  return (
    <fieldset className="split-lines">
      <legend>{t('ops.spreadTitle', { account: held[0].accountName })}</legend>
      <div className="row">
        <Field label={t('ops.spreadTotal')} hint={t('ops.spreadTotalHint')}>
          <AmountInput value={state.source === 'total' ? state.total : String(spreadTotal(lines) || '')} onChange={(v) => recompute('total', v)} />
        </Field>
        <Field label={t('ops.spreadRate')} hint={t('ops.spreadRateHint')}>
          <AmountInput digits={4} value={state.rate} onChange={(rate) => onChange({ ...state, rate })} />
        </Field>
        <Button icon="check" small type="button" disabled={!Number(state.rate)} onClick={() => recompute('rate', '')}>{t('ops.spreadQuarter')}</Button>
      </div>
      {lines.map((l, i) => {
        const p = held[i]
        const name = p.assetName || p.assetCode
        return (
          <div key={l.positionId} className="spread-line">
            <label className="check">
              <input type="checkbox" checked={l.on} onChange={(e) => onChange({ ...state, edits: { ...state.edits, [l.positionId]: { ...state.edits[l.positionId], on: e.target.checked } } })} />
              <span>{name}<span className="sub muted num">{app.fmt.money(holdings[i].value, currency, OP_DIGITS)}</span></span>
            </label>
            {l.on && (
              <div className="row">
                <Field label={t('ops.amount')}><AmountInput required aria-label={`${t('ops.amount')} ${name}`} value={l.amount} onChange={(v) => type(l, 'amount', v)} /></Field>
                {holdings[i].market && <>
                  <Field label={t('ops.quantity')}><AmountInput required digits={8} aria-label={`${t('ops.quantity')} ${name}`} value={l.quantity} onChange={(v) => type(l, 'quantity', v)} /></Field>
                  <Field label={t('ops.unitPrice')}><AmountInput digits={6} aria-label={`${t('ops.unitPrice')} ${name}`} value={l.price} onChange={(v) => type(l, 'price', v)} /></Field>
                </>}
              </div>
            )}
          </div>
        )
      })}
      <p className="num" style={{ margin: 0, textAlign: 'right', fontWeight: 500 }}>{t('ops.spreadSum', { amount: app.fmt.money(spreadTotal(lines), currency, OP_DIGITS) })}</p>
    </fieldset>
  )
}
