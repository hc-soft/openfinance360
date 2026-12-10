import { useState } from 'react'
import { useTranslation } from 'react-i18next'
import { api, download } from '../api/client'
import { useGet, useWrite } from '../api/hooks'
import type { Operation, Position, PreviewRow, RecurringTemplate } from '../api/types'
import { IncomeForm, OperationForm, TransferForm } from '../components/Forms'
import { OperationTable } from '../components/OperationList'
import { ErrorBox, Field, Loading, Modal } from '../components/Ui'
import { useApp } from '../lib/app'
import { num, OP_DIGITS, today, tone } from '../lib/format'

export default function Operations() {
  const app = useApp()
  const { t } = useTranslation()
  const [f, setF] = useState({ accountId: '', positionId: '', operationTypeId: '', from: '', to: '' })
  const [modal, setModal] = useState<'op' | 'transfer' | 'income' | 'import' | 'recurring' | null>(null)
  const qs = new URLSearchParams(Object.entries(f).filter(([, v]) => v)).toString()
  const ops = useGet<Operation[]>(`/operations?limit=1000&${qs}`)
  const positions = useGet<Position[]>('/positions')
  const ps = positions.data ?? []
  const writable = ps.filter((p) => app.canWrite(p.accountId))
  const accounts = [...new Map(ps.map((p) => [p.accountId, p.accountName])).entries()]
  return (
    <>
      <header className="page-head">
        <h1>{t('ops.title')}</h1>
        <div className="toolbar">
          <select className="btn" aria-label={t('app.export')} value="" onChange={(e) => {
            const v = e.target.value
            if (v) download(`/export/${v}`, v.replace('.json', '') === 'workspace' ? 'openfinance360-export.json' : `openfinance360-${v}`)
          }}>
            <option value="">{t('app.export')}…</option>
            <option value="operations.csv">{t('ops.exportCsv')}</option>
            <option value="accounts.csv">{t('ops.exportAccounts')}</option>
            <option value="positions.csv">{t('ops.exportPositions')}</option>
            <option value="workspace.json">{t('ops.exportJson')}</option>
          </select>
          {writable.length > 0 && <>
            <button className="btn" onClick={() => setModal('import')}>{t('app.import')}</button>
            <button className="btn" onClick={() => setModal('recurring')}>{t('ops.recurring')}</button>
            <button className="btn" onClick={() => setModal('income')}>{t('positions.incomeAction')}</button>
            <button className="btn" onClick={() => setModal('transfer')}>{t('accounts.transfer')}</button>
            <button className="btn primary" onClick={() => setModal('op')}>{t('ops.new')}</button>
          </>}
        </div>
      </header>
      <DueTemplates />
      <section className="card">
        <div className="row">
          <Field label={t('nav.accounts')}>
            <select value={f.accountId} onChange={(e) => setF({ ...f, accountId: e.target.value, positionId: '' })}>
              <option value="">{t('app.all')}</option>{accounts.map(([id, n]) => <option key={id} value={id}>{n}</option>)}
            </select>
          </Field>
          <Field label={t('ops.position')}>
            <select value={f.positionId} onChange={(e) => setF({ ...f, positionId: e.target.value })}>
              <option value="">{t('app.all')}</option>
              {ps.filter((p) => !f.accountId || p.accountId === Number(f.accountId)).map((p) => <option key={p.positionId} value={p.positionId}>{p.accountName} › {p.assetCode}</option>)}
            </select>
          </Field>
          <Field label={t('ops.type')}>
            <select value={f.operationTypeId} onChange={(e) => setF({ ...f, operationTypeId: e.target.value })}>
              <option value="">{t('app.all')}</option>{(app.lists.OPERATION_TYPE ?? []).map((v) => <option key={v.listValueId} value={v.listValueId}>{app.label(v)}</option>)}
            </select>
          </Field>
          <Field label={t('app.from')}><input type="date" value={f.from} onChange={(e) => setF({ ...f, from: e.target.value })} /></Field>
          <Field label={t('app.to')}><input type="date" value={f.to} onChange={(e) => setF({ ...f, to: e.target.value })} /></Field>
        </div>
      </section>
      <ErrorBox error={ops.error} />
      {!ops.data ? <Loading /> : <section className="card flush"><OperationTable ops={ops.data} positions={writable} /></section>}
      <Modal title={t('ops.new')} open={modal === 'op'} onClose={() => setModal(null)}><OperationForm positions={writable} onDone={() => setModal(null)} /></Modal>
      <Modal title={t('ops.transferTitle')} open={modal === 'transfer'} onClose={() => setModal(null)}><TransferForm positions={writable} onDone={() => setModal(null)} /></Modal>
      <Modal title={t('ops.incomeTitle')} open={modal === 'income'} onClose={() => setModal(null)}><IncomeForm positions={writable} onDone={() => setModal(null)} /></Modal>
      <Modal title={t('ops.importTitle')} open={modal === 'import'} onClose={() => setModal(null)} wide><ImportForm positions={writable} onDone={() => setModal(null)} /></Modal>
      <Modal title={t('ops.recurring')} open={modal === 'recurring'} onClose={() => setModal(null)} wide><RecurringEditor positions={writable} /></Modal>
    </>
  )
}

function DueTemplates() {
  const app = useApp()
  const { t } = useTranslation()
  const due = useGet<RecurringTemplate[]>('/recurring/due')
  const positions = useGet<Position[]>('/positions')
  // Market-priced positions (ETF, stocks): the units can be entered; left empty, the server uses the last known price.
  const [open, setOpen] = useState<number | null>(null)
  const [units, setUnits] = useState({ quantity: '', unitPrice: '' })
  const confirm = useWrite(
    (id: number) => api('POST', `/recurring/${id}/confirm`, id === open ? { quantity: units.quantity ? Number(units.quantity) : null, unitPrice: units.unitPrice ? Number(units.unitPrice) : null } : {}),
    () => { setOpen(null); setUnits({ quantity: '', unitPrice: '' }) },
  )
  if (!due.data?.length) return null
  const name = (id: number) => positions.data?.find((p) => p.positionId === id)
  const isMarket = (r: RecurringTemplate) => name(r.positionId)?.valuationMode === 'MARKET_PRICE' && r.operationTypeCode !== 'DIVIDEND'
  return (
    <section className="card">
      <h2 style={{ marginBottom: 8 }}>{t('ops.due')}</h2>
      <ErrorBox error={confirm.error} />
      {due.data.map((r) => (
        <div key={r.recurringTemplateId}>
          <div className="alloc-row">
            <span className="num small muted" style={{ width: 90 }}>{app.fmt.date(r.nextDate, 'short')}</span>
            <span className="grow">{app.label(r.operationTypeId)} · {name(r.positionId)?.accountName} › {name(r.positionId)?.assetCode}{r.destinationPositionId ? ` → ${name(r.destinationPositionId)?.assetCode}` : ''}</span>
            <span className="num" style={{ fontWeight: 500 }}>{app.fmt.money(r.amount, undefined, OP_DIGITS)}</span>
            {isMarket(r) && open !== r.recurringTemplateId
              ? <button className="btn small primary" onClick={() => { setOpen(r.recurringTemplateId); setUnits({ quantity: '', unitPrice: '' }) }}>{t('ops.confirm')}</button>
              : open !== r.recurringTemplateId && <button className="btn small primary" disabled={confirm.isPending} onClick={() => confirm.mutate(r.recurringTemplateId)}>{t('ops.confirm')}</button>}
          </div>
          {open === r.recurringTemplateId && (
            <form className="form" onSubmit={(e) => { e.preventDefault(); confirm.mutate(r.recurringTemplateId) }}>
              <p className="small muted" style={{ margin: 0 }}>{t('ops.confirmUnitsHint')}</p>
              <div className="row">
                <Field label={t('ops.quantity')}><input type="number" step="any" min="0" value={units.quantity} onChange={(e) => setUnits({ ...units, quantity: e.target.value })} /></Field>
                <Field label={t('ops.unitPrice')}><input type="number" step="any" min="0" value={units.unitPrice} onChange={(e) => setUnits({ ...units, unitPrice: e.target.value })} /></Field>
              </div>
              <div className="form-actions">
                <button type="button" className="btn ghost" onClick={() => setOpen(null)}>{t('app.cancel')}</button>
                <button className="btn primary" disabled={confirm.isPending}>{t('ops.confirm')}</button>
              </div>
            </form>
          )}
        </div>
      ))}
    </section>
  )
}

function RecurringEditor({ positions }: { positions: Position[] }) {
  const app = useApp()
  const { t } = useTranslation()
  const list = useGet<RecurringTemplate[]>('/recurring')
  const types = app.lists.OPERATION_TYPE ?? []
  const [f, setF] = useState({ positionId: positions[0]?.positionId ?? 0, operationTypeId: app.byCode('OPERATION_TYPE', 'DIVIDEND')?.listValueId ?? 0, destinationPositionId: 0, amount: '', frequency: 'QUARTERLY', nextDate: today(), comment: '' })
  const add = useWrite(() => api('POST', '/recurring', { ...f, amount: Number(f.amount), destinationPositionId: f.destinationPositionId || null, comment: f.comment || null }))
  const del = useWrite((id: number) => api('DELETE', `/recurring/${id}`))
  const pname = (id: number | null) => { const p = positions.find((x) => x.positionId === id); return p ? `${p.accountName} › ${p.assetCode}` : '' }
  return (
    <div className="form">
      {(list.data ?? []).map((r) => (
        <div key={r.recurringTemplateId} className="alloc-row">
          <span className="grow">{app.label(r.operationTypeId)} · {pname(r.positionId)}{r.destinationPositionId ? ` → ${pname(r.destinationPositionId)}` : ''}<span className="small muted"> · {t(`ops.${r.frequency}`)} · {app.fmt.date(r.nextDate, 'short')}</span></span>
          <span className="num">{app.fmt.money(r.amount, undefined, OP_DIGITS)}</span>
          <button className="btn ghost small danger" onClick={() => del.mutate(r.recurringTemplateId)}>{t('app.delete')}</button>
        </div>
      ))}
      <h3 style={{ margin: '12px 0 0', fontSize: 14 }}>{t('ops.addTemplate')}</h3>
      <ErrorBox error={add.error} />
      <form className="form" onSubmit={(e) => { e.preventDefault(); add.mutate(undefined) }}>
        <div className="row">
          <Field label={t('ops.type')}><select value={f.operationTypeId} onChange={(e) => setF({ ...f, operationTypeId: Number(e.target.value) })}>{types.filter((v) => v.code !== 'VALUATION').map((v) => <option key={v.listValueId} value={v.listValueId}>{app.label(v)}</option>)}</select></Field>
          <Field label={t('ops.position')}><select value={f.positionId} onChange={(e) => setF({ ...f, positionId: Number(e.target.value) })}>{positions.map((p) => <option key={p.positionId} value={p.positionId}>{pname(p.positionId)}</option>)}</select></Field>
          <Field label={t('ops.destination')}><select value={f.destinationPositionId || ''} onChange={(e) => setF({ ...f, destinationPositionId: Number(e.target.value) })}><option value="">—</option>{positions.filter((p) => p.positionId !== f.positionId).map((p) => <option key={p.positionId} value={p.positionId}>{pname(p.positionId)}</option>)}</select></Field>
        </div>
        <div className="row">
          <Field label={t('ops.amount')}><input type="number" step="any" min="0" required value={f.amount} onChange={(e) => setF({ ...f, amount: e.target.value })} /></Field>
          <Field label={t('ops.frequency')}><select value={f.frequency} onChange={(e) => setF({ ...f, frequency: e.target.value })}>{['MONTHLY', 'QUARTERLY', 'YEARLY'].map((x) => <option key={x} value={x}>{t(`ops.${x}`)}</option>)}</select></Field>
          <Field label={t('ops.nextDate')}><input type="date" required value={f.nextDate} onChange={(e) => setF({ ...f, nextDate: e.target.value })} /></Field>
        </div>
        <Field label={t('app.comment')}><input value={f.comment} onChange={(e) => setF({ ...f, comment: e.target.value })} /></Field>
        <div className="form-actions"><button className="btn primary">{t('app.add')}</button></div>
      </form>
    </div>
  )
}

interface Mapping { delimiter: string; skipRows: number; dateColumn: string; dateFormat: string; amountColumn: string; debitColumn: string; quantityColumn: string; typeColumn: string; commentColumn: string; decimalSeparator: string }

function ImportForm({ positions, onDone }: { positions: Position[]; onDone: () => void }) {
  const app = useApp()
  const { t } = useTranslation()
  const saved = useGet<{ institution: string; mapping: Mapping }[]>('/import/mappings')
  const [positionId, setPositionId] = useState(positions[0]?.positionId ?? 0)
  const [format, setFormat] = useState('CSV')
  const [file, setFile] = useState<File | null>(null)
  const [dateOrder, setDateOrder] = useState('AUTO')
  const [institution, setInstitution] = useState('')
  const [m, setM] = useState<Mapping>({ delimiter: ';', skipRows: 1, dateColumn: '0', dateFormat: 'dd/MM/yyyy', amountColumn: '1', debitColumn: '', quantityColumn: '', typeColumn: '', commentColumn: '2', decimalSeparator: ',' })
  const [rows, setRows] = useState<(PreviewRow & { keep: boolean })[] | null>(null)
  const [fileName, setFileName] = useState('')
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
    return api<{ fileName: string; rows: PreviewRow[] }>('POST', `/import/preview?${p}`, fd)
  }, (r) => { setFileName(r.fileName); setRows(r.rows.map((x) => ({ ...x, keep: !x.duplicate }))) })
  const confirm = useWrite(() => api<{ created: number }>('POST', '/import/confirm', { positionId, fileName, rows: rows!.filter((r) => r.keep) }), () => onDone())
  const set = (k: keyof Mapping) => (e: React.ChangeEvent<HTMLInputElement | HTMLSelectElement>) => setM({ ...m, [k]: k === 'skipRows' ? Number(e.target.value) : e.target.value })
  const kept = rows?.filter((r) => r.keep).length ?? 0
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
                if (s) setM({ ...m, ...Object.fromEntries(Object.entries(s.mapping).map(([k, v]) => [k, v ?? ''])) } as Mapping)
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
            <Field label={t('ops.commentColumn')}><input value={m.commentColumn} onChange={set('commentColumn')} /></Field>
          </div>
        </>
      )}
      <div className="form-actions"><button className="btn" disabled={!file || preview.isPending} onClick={() => preview.mutate(undefined)}>{t('ops.preview')}</button></div>
      {rows && (
        <>
          <table className="data num">
            <thead><tr><th><span className="sr-only">✓</span></th><th>{t('app.date')}</th><th className="left">{t('ops.type')}</th><th>{t('ops.amount')}</th><th>{t('ops.quantity')}</th><th className="left">{t('app.comment')}</th></tr></thead>
            <tbody>
              {rows.map((r, i) => (
                <tr key={i} style={{ opacity: r.keep ? 1 : 0.5 }}>
                  <td><input type="checkbox" checked={r.keep} onChange={(e) => setRows(rows.map((x, j) => (j === i ? { ...x, keep: e.target.checked } : x)))} aria-label={r.comment ?? r.date} /></td>
                  <td>{app.fmt.date(r.date, 'short')}{r.duplicate && <span className="sub loss">{t('ops.duplicate')}</span>}</td>
                  <td className="left">{app.label(r.operationTypeId)}</td>
                  <td className={tone(r.amount)}>{app.fmt.signedMoney(r.amount, undefined, OP_DIGITS)}</td>
                  <td>{r.quantity != null ? app.fmt.number(num(r.quantity), 8) : ''}</td>
                  <td className="left muted">{r.comment}</td>
                </tr>
              ))}
            </tbody>
          </table>
          <div className="form-actions"><button className="btn primary" disabled={kept === 0 || confirm.isPending} onClick={() => confirm.mutate(undefined)}>{t('ops.importN', { count: kept })}</button></div>
        </>
      )}
    </div>
  )
}
