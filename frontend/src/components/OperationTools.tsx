import { useRef, useState } from 'react'
import { useTranslation } from 'react-i18next'
import { api, download } from '../api/client'
import { useGet, useWrite } from '../api/hooks'
import type { Frequency, ImportAction, ImportPreview, Position, PreviewRow, RecurringTemplate } from '../api/types'
import { ErrorBox, Field, FormActions } from './Ui'
import { useApp } from '../lib/app'
import { num, OP_DIGITS, today, tone } from '../lib/format'
import { Button, IconButton } from './Button'
import { Icon } from './Icons'

/** Export menu: operations / accounts / positions CSV and the whole workspace as JSON. */
export function ExportMenu() {
  const { t } = useTranslation()
  return (
    <span className="btn select-btn"><Icon.download /><select aria-label={t('app.export')} value="" onChange={(e) => {
      const v = e.target.value
      if (v) download(`/export/${v}`, v.replace('.json', '') === 'workspace' ? 'openfinance360-export.json' : `openfinance360-${v}`)
    }}>
      <option value="">{t('app.export')}…</option>
      <option value="operations.csv">{t('ops.exportCsv')}</option>
      <option value="accounts.csv">{t('ops.exportAccounts')}</option>
      <option value="positions.csv">{t('ops.exportPositions')}</option>
      <option value="workspace.json">{t('ops.exportJson')}</option>
    </select></span>
  )
}

/** Due recurring operations (DCA, dividends…) to confirm; limited to the given positions when set. */
export function DueTemplates({ positionIds }: { positionIds?: number[] }) {
  const app = useApp()
  const { t } = useTranslation()
  const due = useGet<RecurringTemplate[]>('/recurring/due')
  const positions = useGet<Position[]>('/positions')
  // Market-priced positions (ETF, stocks): the units can be entered; left empty, the server uses the last known price.
  const [open, setOpen] = useState<number | null>(null)
  const [units, setUnits] = useState({ quantity: '', unitPrice: '' })
  const confirm = useWrite(
    // The occurrence tells the server which date is confirmed: a second request for the same one is refused.
    ({ recurringTemplateId: id, nextDate }: RecurringTemplate) => api('POST', `/recurring/${id}/confirm`, { occurrence: nextDate, ...(id === open ? { quantity: units.quantity ? Number(units.quantity) : null, unitPrice: units.unitPrice ? Number(units.unitPrice) : null } : {}) }),
    () => { setOpen(null); setUnits({ quantity: '', unitPrice: '' }) },
  )
  // Sent and not refused: the button stays off until the list comes back with the next date, so a double click counts once.
  const sent = useRef(new Set<string>())
  const occurrence = (r: RecurringTemplate) => `${r.recurringTemplateId}:${r.nextDate}`
  const send = (r: RecurringTemplate) => {
    if (sent.current.has(occurrence(r))) return
    sent.current.add(occurrence(r))
    confirm.mutate(r, { onError: () => { sent.current.delete(occurrence(r)); due.refetch() } })
  }
  const rows = (due.data ?? []).filter((r) => !positionIds || positionIds.includes(r.positionId))
  if (!rows.length) return null
  const name = (id: number) => positions.data?.find((p) => p.positionId === id)
  const isMarket = (r: RecurringTemplate) => name(r.positionId)?.valuationMode === 'MARKET_PRICE' && r.operationTypeCode !== 'DIVIDEND'
  return (
    <section className="card">
      <h2 style={{ marginBottom: 8 }}>{t('ops.due')}</h2>
      <ErrorBox error={confirm.error} />
      {rows.map((r) => (
        <div key={r.recurringTemplateId}>
          <div className="alloc-row">
            <span className="num small muted" style={{ width: 90 }}>{app.fmt.date(r.nextDate, 'short')}</span>
            <span className="grow">{app.label(r.operationTypeId)} · {name(r.positionId)?.accountName} › {name(r.positionId)?.assetCode}{r.destinationPositionId ? ` → ${name(r.destinationPositionId)?.assetCode}` : ''}</span>
            <span className="num" style={{ fontWeight: 500 }}>{app.fmt.money(r.amount, undefined, OP_DIGITS)}</span>
            {isMarket(r) && open !== r.recurringTemplateId
              ? <Button icon="check" small primary onClick={() => { setOpen(r.recurringTemplateId); setUnits({ quantity: '', unitPrice: '' }) }}>{t('ops.confirm')}</Button>
              : open !== r.recurringTemplateId && <Button icon="check" small primary disabled={confirm.isPending || sent.current.has(occurrence(r))} onClick={() => send(r)}>{t('ops.confirm')}</Button>}
          </div>
          {open === r.recurringTemplateId && (
            <form className="form" onSubmit={(e) => { e.preventDefault(); send(r) }}>
              <p className="small muted" style={{ margin: 0 }}>{t('ops.confirmUnitsHint')}</p>
              <div className="row">
                <Field label={t('ops.quantity')}><input type="number" step="any" min="0" value={units.quantity} onChange={(e) => setUnits({ ...units, quantity: e.target.value })} /></Field>
                <Field label={t('ops.unitPrice')}><input type="number" step="any" min="0" value={units.unitPrice} onChange={(e) => setUnits({ ...units, unitPrice: e.target.value })} /></Field>
              </div>
              <div className="form-actions">
                <Button icon="close" ghost type="button" onClick={() => setOpen(null)}>{t('app.cancel')}</Button>
                <Button icon="check" primary disabled={confirm.isPending}>{t('ops.confirm')}</Button>
              </div>
            </form>
          )}
        </div>
      ))}
    </section>
  )
}

export const FREQUENCIES: Frequency[] = ['MONTHLY', 'QUARTERLY', 'SEMIANNUAL', 'YEARLY']
const MONTHS: Record<string, number> = { MONTHLY: 1, QUARTERLY: 3, SEMIANNUAL: 6, YEARLY: 12 }
const DCA_TYPES = ['DEPOSIT', 'BUY', 'TRANSFER']

/**
 * DCA plan of a position: its recurring deposits, buys and incoming transfers (confirmed one by one when due,
 * and repeated by Projections until their end date).
 */
export function DcaPlan({ position, sources, write }: { position: Position; sources: Position[]; write: boolean }) {
  const app = useApp()
  const { t } = useTranslation()
  const list = useGet<RecurringTemplate[]>('/recurring')
  const types = (app.lists.OPERATION_TYPE ?? []).filter((v) => DCA_TYPES.includes(v.code))
  const blank = { operationTypeId: app.byCode('OPERATION_TYPE', 'DEPOSIT')?.listValueId ?? 0, destinationPositionId: 0, amount: '', frequency: 'MONTHLY', nextDate: today(), endDate: '', comment: '' }
  const [f, setF] = useState(blank)
  const isTransfer = types.find((v) => v.listValueId === f.operationTypeId)?.code === 'TRANSFER'
  const add = useWrite(() => api('POST', '/recurring', {
    ...f, positionId: position.positionId, amount: Number(f.amount), destinationPositionId: isTransfer ? f.destinationPositionId || null : null,
    endDate: f.endDate || null, comment: f.comment || null,
  }), () => setF(blank))
  const toggle = useWrite((r: RecurringTemplate) => api('PUT', `/recurring/${r.recurringTemplateId}`, { ...r, active: !r.active }))
  const del = useWrite((id: number) => api('DELETE', `/recurring/${id}`))
  const plans = (list.data ?? []).filter((r) => r.positionId === position.positionId && DCA_TYPES.includes(r.operationTypeCode))
  const pname = (id: number | null) => { const p = sources.find((x) => x.positionId === id); return p ? `${p.accountName} › ${p.assetCode}` : '' }
  const yearly = plans.filter((r) => r.active).reduce((sum, r) => sum + num(r.amount) * 12 / (MONTHS[r.frequency] ?? 3), 0)
  return (
    <section className="card" aria-labelledby={`dca-${position.positionId}`}>
      <div className="card-head">
        <h2 id={`dca-${position.positionId}`}>{t('dca.title')}</h2>
        {yearly > 0 && <span className="small muted num">{t('dca.perYear', { amount: app.fmt.money(yearly, position.currency) })}</span>}
      </div>
      <p className="small muted" style={{ marginTop: 0 }}>{t('dca.intro')}</p>
      <ErrorBox error={add.error ?? toggle.error ?? del.error} />
      {plans.length === 0 && <p className="muted small">{t('dca.none')}</p>}
      {plans.map((r) => (
        <div key={r.recurringTemplateId} className="alloc-row" style={r.active ? undefined : { opacity: 0.55 }}>
          <span className="num" style={{ minWidth: 90, fontWeight: 500 }}>{app.fmt.money(r.amount, position.currency, OP_DIGITS)}</span>
          <span className="grow small">
            {t(`ops.${r.frequency}`)} · {app.label(r.operationTypeId)}{r.destinationPositionId ? ` ← ${pname(r.destinationPositionId)}` : ''}
            <span className="muted"> · {t('dca.next', { date: app.fmt.date(r.nextDate, 'short') })}{r.endDate ? ` · ${t('dca.until', { date: app.fmt.date(r.endDate, 'short') })}` : ''}{r.active ? '' : ` · ${t('dca.paused')}`}</span>
          </span>
          {write && <>
            <IconButton icon={r.active ? 'pause' : 'play'} label={t(r.active ? 'dca.pause' : 'dca.resume')} onClick={() => toggle.mutate(r)} />
            <IconButton icon="trash" label={t('app.delete')} danger onClick={() => del.mutate(r.recurringTemplateId)} />
          </>}
        </div>
      ))}
      {write && (
        <form className="form" style={{ marginTop: 12 }} onSubmit={(e) => { e.preventDefault(); add.mutate(undefined) }}>
          <div className="row">
            <Field label={t('ops.amount')}><input type="number" step="any" min="0" required value={f.amount} onChange={(e) => setF({ ...f, amount: e.target.value })} /></Field>
            <Field label={t('ops.frequency')}><select value={f.frequency} onChange={(e) => setF({ ...f, frequency: e.target.value })}>{FREQUENCIES.map((x) => <option key={x} value={x}>{t(`ops.${x}`)}</option>)}</select></Field>
            <Field label={t('ops.type')}><select value={f.operationTypeId} onChange={(e) => setF({ ...f, operationTypeId: Number(e.target.value) })}>{types.map((v) => <option key={v.listValueId} value={v.listValueId}>{app.label(v)}</option>)}</select></Field>
          </div>
          <div className="row">
            {isTransfer && (
              <Field label={t('dca.from')}><select required value={f.destinationPositionId || ''} onChange={(e) => setF({ ...f, destinationPositionId: Number(e.target.value) })}>
                <option value="">—</option>{sources.filter((p) => p.positionId !== position.positionId).map((p) => <option key={p.positionId} value={p.positionId}>{pname(p.positionId)}</option>)}
              </select></Field>
            )}
            <Field label={t('dca.firstDate')}><input type="date" required value={f.nextDate} onChange={(e) => setF({ ...f, nextDate: e.target.value })} /></Field>
            <Field label={t('dca.endDate')} hint={t('dca.endDateHint')}><input type="date" min={f.nextDate} value={f.endDate} onChange={(e) => setF({ ...f, endDate: e.target.value })} /></Field>
          </div>
          <div className="form-actions"><Button icon="plus" primary disabled={add.isPending}>{t('dca.add')}</Button></div>
        </form>
      )}
    </section>
  )
}

/** Recurring templates of the given positions; the destination can be any writable position. */
export function RecurringEditor({ positions, destinations = positions }: { positions: Position[]; destinations?: Position[] }) {
  const app = useApp()
  const { t } = useTranslation()
  const list = useGet<RecurringTemplate[]>('/recurring')
  const types = app.lists.OPERATION_TYPE ?? []
  const [f, setF] = useState({ positionId: positions[0]?.positionId ?? 0, operationTypeId: app.byCode('OPERATION_TYPE', 'DIVIDEND')?.listValueId ?? 0, destinationPositionId: 0, amount: '', frequency: 'QUARTERLY', nextDate: today(), endDate: '', comment: '' })
  const add = useWrite(() => api('POST', '/recurring', { ...f, amount: Number(f.amount), destinationPositionId: f.destinationPositionId || null, endDate: f.endDate || null, comment: f.comment || null }))
  const del = useWrite((id: number) => api('DELETE', `/recurring/${id}`))
  const pname = (id: number | null) => { const p = destinations.find((x) => x.positionId === id); return p ? `${p.accountName} › ${p.assetCode}` : '' }
  return (
    <div className="form">
      {(list.data ?? []).filter((r) => positions.some((p) => p.positionId === r.positionId)).map((r) => (
        <div key={r.recurringTemplateId} className="alloc-row">
          <span className="grow">{app.label(r.operationTypeId)} · {pname(r.positionId)}{r.destinationPositionId ? ` → ${pname(r.destinationPositionId)}` : ''}<span className="small muted"> · {t(`ops.${r.frequency}`)} · {app.fmt.date(r.nextDate, 'short')}{r.endDate ? ` · ${t('dca.until', { date: app.fmt.date(r.endDate, 'short') })}` : ''}{r.active ? '' : ` · ${t('dca.paused')}`}</span></span>
          <span className="num">{app.fmt.money(r.amount, undefined, OP_DIGITS)}</span>
          <IconButton icon="trash" label={t('app.delete')} danger onClick={() => del.mutate(r.recurringTemplateId)} />
        </div>
      ))}
      <h3 style={{ margin: '12px 0 0', fontSize: 14 }}>{t('ops.addTemplate')}</h3>
      <ErrorBox error={add.error} />
      <form className="form" onSubmit={(e) => { e.preventDefault(); add.mutate(undefined) }}>
        <div className="row">
          <Field label={t('ops.type')}><select value={f.operationTypeId} onChange={(e) => setF({ ...f, operationTypeId: Number(e.target.value) })}>{types.filter((v) => v.code !== 'VALUATION').map((v) => <option key={v.listValueId} value={v.listValueId}>{app.label(v)}</option>)}</select></Field>
          <Field label={t('ops.position')}><select value={f.positionId} onChange={(e) => setF({ ...f, positionId: Number(e.target.value) })}>{positions.map((p) => <option key={p.positionId} value={p.positionId}>{pname(p.positionId)}</option>)}</select></Field>
          <Field label={t('ops.destination')}><select value={f.destinationPositionId || ''} onChange={(e) => setF({ ...f, destinationPositionId: Number(e.target.value) })}><option value="">—</option>{destinations.filter((p) => p.positionId !== f.positionId).map((p) => <option key={p.positionId} value={p.positionId}>{pname(p.positionId)}</option>)}</select></Field>
        </div>
        <div className="row">
          <Field label={t('ops.amount')}><input type="number" step="any" min="0" required value={f.amount} onChange={(e) => setF({ ...f, amount: e.target.value })} /></Field>
          <Field label={t('ops.frequency')}><select value={f.frequency} onChange={(e) => setF({ ...f, frequency: e.target.value })}>{FREQUENCIES.map((x) => <option key={x} value={x}>{t(`ops.${x}`)}</option>)}</select></Field>
          <Field label={t('ops.nextDate')}><input type="date" required value={f.nextDate} onChange={(e) => setF({ ...f, nextDate: e.target.value })} /></Field>
          <Field label={t('dca.endDate')}><input type="date" min={f.nextDate} value={f.endDate} onChange={(e) => setF({ ...f, endDate: e.target.value })} /></Field>
        </div>
        <Field label={t('app.comment')}><input value={f.comment} onChange={(e) => setF({ ...f, comment: e.target.value })} /></Field>
        <div className="form-actions"><Button icon="plus" primary>{t('app.add')}</Button></div>
      </form>
    </div>
  )
}

interface Mapping { delimiter: string; skipRows: number; dateColumn: string; dateFormat: string; amountColumn: string; debitColumn: string; quantityColumn: string; typeColumn: string; payeeColumn: string; commentColumn: string; idColumn: string; decimalSeparator: string }

/**
 * What to do by default with a previewed line: a line already imported (same id or fingerprint) is skipped;
 * a line that matches an operation without ids is matched, so the next imports recognise it.
 */
export function defaultImportAction(r: PreviewRow): ImportAction {
  if (r.match === 'EXTERNAL_ID' || r.match === 'HASH') return 'SKIP'
  if (r.match === 'SAME_DAY' || r.match === 'NEAR_DATE') return 'LINK'
  return r.duplicate ? 'SKIP' : 'IMPORT'
}

/** CSV / QIF / OFX import into one of the given positions, with a preview and duplicate detection. */
export function ImportForm({ positions, onDone }: { positions: Position[]; onDone: () => void }) {
  const app = useApp()
  const { t } = useTranslation()
  const saved = useGet<{ institution: string; mapping: Mapping }[]>('/import/mappings')
  const [positionId, setPositionId] = useState(positions[0]?.positionId ?? 0)
  const [format, setFormat] = useState('CSV')
  const [file, setFile] = useState<File | null>(null)
  const [dateOrder, setDateOrder] = useState('AUTO')
  const [institution, setInstitution] = useState('')
  const [m, setM] = useState<Mapping>({ delimiter: ';', skipRows: 1, dateColumn: '0', dateFormat: 'dd/MM/yyyy', amountColumn: '1', debitColumn: '', quantityColumn: '', typeColumn: '', payeeColumn: '2', commentColumn: '', idColumn: '', decimalSeparator: ',' })
  const [rows, setRows] = useState<(PreviewRow & { action: ImportAction })[] | null>(null)
  const [fileName, setFileName] = useState('')
  const [accountRef, setAccountRef] = useState<string | null>(null)
  const [mappedPositionId, setMappedPositionId] = useState<number | null>(null)
  const preview = useWrite(async () => {
    const fd = new FormData()
    fd.append('file', file!)
    const clean = Object.fromEntries(Object.entries(m).filter(([, v]) => v !== ''))
    const p = new URLSearchParams({ positionId: String(positionId), format, mapping: JSON.stringify(clean) })
    if (format === 'QIF') {
      p.set('dateOrder', dateOrder)
      // When every date of the file is ambiguous (day and month both 12 or less), follow the user's language.
      p.set('ambiguousDateOrder', app.lang.startsWith('en') ? 'MDY' : 'DMY')
    }
    if (format === 'CSV' && institution) await api('PUT', '/import/mappings', { institution, mapping: clean })
    return api<ImportPreview>('POST', `/import/preview?${p}`, fd)
  }, (r) => {
    setFileName(r.fileName)
    setAccountRef(r.accountRef ?? null)
    setMappedPositionId(r.mappedPositionId ?? null)
    setRows(r.rows.map((x) => ({ ...x, action: defaultImportAction(x) })))
  })
  // Lines of operations already recorded that carry a category: they can fill its categories.
  const [fillCategories, setFillCategories] = useState(true)
  const hasCategory = (r: PreviewRow) => !!r.category || (r.splits?.length ?? 0) > 0
  const categorisable = rows?.filter((r) => r.matchedOperationId != null && hasCategory(r) && r.action !== 'IMPORT').length ?? 0
  const confirm = useWrite(() => api<{ created: number; linked: number }>('POST', '/import/confirm', {
    positionId, fileName, accountRef, readCount: rows!.length, fillCategories,
    rows: rows!.flatMap((r) => r.action !== 'SKIP' ? [r]
      : fillCategories && r.matchedOperationId != null && hasCategory(r) ? [{ ...r, action: 'CATEGORIZE' }] : []),
  }), () => onDone())
  const set = (k: keyof Mapping) => (e: React.ChangeEvent<HTMLInputElement | HTMLSelectElement>) => setM({ ...m, [k]: k === 'skipRows' ? Number(e.target.value) : e.target.value })
  const kept = rows?.filter((r) => r.action === 'IMPORT').length ?? 0
  const linked = rows?.filter((r) => r.action === 'LINK').length ?? 0
  const mapped = mappedPositionId != null ? positions.find((p) => p.positionId === mappedPositionId) : undefined
  const matchLabel = (r: PreviewRow) => r.match ? t(`ops.match${r.match}`, { date: r.matchedDate ? app.fmt.date(r.matchedDate, 'short') : '' }) : null
  return (
    <div className="form">
      <ErrorBox error={preview.error ?? confirm.error} />
      <div className="row">
        <Field label={t('ops.position')}><select value={positionId} onChange={(e) => setPositionId(Number(e.target.value))}>{positions.map((p) => <option key={p.positionId} value={p.positionId}>{p.accountName} › {p.assetCode}</option>)}</select></Field>
        <Field label={t('ops.format')}><select value={format} onChange={(e) => setFormat(e.target.value)}><option>CSV</option><option>QIF</option><option>OFX</option></select></Field>
        <Field label={t('ops.file')}><input type="file" accept=".csv,.txt,.qif,.ofx,.qfx" onChange={(e) => setFile(e.target.files?.[0] ?? null)} /></Field>
        {format === 'QIF' && (
          <Field label={t('ops.dateOrder')}>
            <select value={dateOrder} onChange={(e) => setDateOrder(e.target.value)}>
              <option value="AUTO">{t('ops.dateOrderAuto')}</option>
              <option value="DMY">{t('ops.dateOrderDMY')}</option>
              <option value="MDY">{t('ops.dateOrderMDY')}</option>
            </select>
          </Field>
        )}
      </div>
      {format === 'CSV' && (
        <>
          <div className="row">
            <Field label={t('ops.institution')}>
              <input list="inst" value={institution} onChange={(e) => {
                setInstitution(e.target.value)
                const s = saved.data?.find((x) => x.institution === e.target.value)
                // A mapping saved before the payee column existed leaves it empty.
                if (s) setM({ ...m, payeeColumn: '', ...Object.fromEntries(Object.entries(s.mapping).map(([k, v]) => [k, v ?? ''])) } as Mapping)
              }} />
              <datalist id="inst">{saved.data?.map((s) => <option key={s.institution} value={s.institution} />)}</datalist>
            </Field>
            <Field label={t('ops.delimiter')}><select value={m.delimiter} onChange={set('delimiter')}><option value=";">;</option><option value=",">,</option><option value="tab">Tab</option></select></Field>
            <Field label={t('ops.decimal')}><select value={m.decimalSeparator} onChange={set('decimalSeparator')}><option value=",">,</option><option value=".">.</option></select></Field>
            <Field label={t('ops.skipRows')}><input type="number" min="0" value={m.skipRows} onChange={set('skipRows')} /></Field>
          </div>
          <div className="row">
            <Field label={t('ops.dateColumn')}><input value={m.dateColumn} onChange={set('dateColumn')} /></Field>
            <Field label={t('ops.dateFormat')}><input value={m.dateFormat} onChange={set('dateFormat')} /></Field>
            <Field label={t('ops.amountColumn')}><input value={m.amountColumn} onChange={set('amountColumn')} /></Field>
            <Field label={t('ops.debitColumn')}><input value={m.debitColumn} onChange={set('debitColumn')} /></Field>
          </div>
          <div className="row">
            <Field label={t('ops.quantityColumn')}><input value={m.quantityColumn} onChange={set('quantityColumn')} /></Field>
            <Field label={t('ops.typeColumn')}><input value={m.typeColumn} onChange={set('typeColumn')} /></Field>
            <Field label={t('ops.payeeColumn')}><input value={m.payeeColumn} onChange={set('payeeColumn')} /></Field>
            <Field label={t('ops.commentColumn')}><input value={m.commentColumn} onChange={set('commentColumn')} /></Field>
            <Field label={t('ops.idColumn')}><input value={m.idColumn} onChange={set('idColumn')} /></Field>
          </div>
        </>
      )}
      <div className="form-actions"><Button icon="eye" disabled={!file || preview.isPending} onClick={() => preview.mutate(undefined)}>{t('ops.preview')}</Button></div>
      {rows && (
        <>
          {accountRef && mappedPositionId != null && (
            <p className="alert warn">{t('ops.accountMapped', { ref: accountRef, position: mapped ? `${mapped.accountName} › ${mapped.assetCode}` : `#${mappedPositionId}` })}</p>
          )}
          {rows.some((r) => r.matchedOperationId != null) && <p className="muted">{t('ops.linkHint')}</p>}
          <div className="table-scroll">
            <table className="data num">
              <thead><tr><th className="left">{t('ops.action')}</th><th>{t('app.date')}</th><th className="left">{t('ops.type')}</th><th>{t('ops.amount')}</th><th>{t('ops.quantity')}</th>{rows.some((r) => r.category || r.splits?.length) && <th className="left">{t('cat.category')}</th>}{rows.some((r) => r.payee) && <th className="left">{t('ops.payee')}</th>}<th className="left">{t('app.comment')}</th></tr></thead>
              <tbody>
                {rows.map((r, i) => (
                  <tr key={i} style={{ opacity: r.action === 'SKIP' ? 0.5 : 1 }}>
                    <td className="left">
                      <select value={r.action} aria-label={`${t('ops.action')} ${r.payee ?? r.comment ?? r.date}`}
                        onChange={(e) => setRows(rows.map((x, j) => (j === i ? { ...x, action: e.target.value as ImportAction } : x)))}>
                        <option value="IMPORT">{t('ops.actionIMPORT')}</option>
                        {r.matchedOperationId != null && <option value="LINK">{t('ops.actionLINK')}</option>}
                        <option value="SKIP">{t('ops.actionSKIP')}</option>
                      </select>
                    </td>
                    <td>{app.fmt.date(r.date, 'short')}{r.match && <span className={`sub ${r.match === 'NEAR_DATE' ? 'muted' : 'loss'}`}>{matchLabel(r)}</span>}</td>
                    <td className="left">{app.label(r.operationTypeId)}</td>
                    <td className={tone(r.amount)}>{app.fmt.signedMoney(r.amount, undefined, OP_DIGITS)}</td>
                    <td>{r.quantity != null ? app.fmt.number(num(r.quantity), 8) : ''}</td>
                    {rows.some((x) => x.category || x.splits?.length) && (
                      <td className="left" title={r.splits?.map((s) => `${s.category ?? '—'} : ${s.amount}`).join('\n')}>
                        {r.splits?.length ? t('cat.splitN', { count: r.splits.length }) : r.category?.replace(':', ' › ')}
                      </td>
                    )}
                    {rows.some((x) => x.payee) && <td className="left">{r.payee}</td>}
                    <td className="left muted">{r.comment}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
          <FormActions icon="upload" label={t('ops.importN', { count: kept })} busy={confirm.isPending} disabled={kept + linked === 0 && !(fillCategories && categorisable > 0)} onSave={() => confirm.mutate(undefined)} />
          <div className="form-actions">
            {linked > 0 && <span className="muted">{t('ops.linkN', { count: linked })}</span>}
            {categorisable > 0 && (
              <label className="check" style={{ marginRight: 'auto' }}>
                <input type="checkbox" checked={fillCategories} onChange={(e) => setFillCategories(e.target.checked)} />
                {t('cat.fillExisting', { count: categorisable })}
              </label>
            )}
          </div>
        </>
      )}
    </div>
  )
}
