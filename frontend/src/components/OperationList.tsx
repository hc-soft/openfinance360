import { useState } from 'react'
import { useTranslation } from 'react-i18next'
import { api } from '../api/client'
import { useWrite } from '../api/hooks'
import type { Operation, Position } from '../api/types'
import { useApp } from '../lib/app'
import { num, OP_DIGITS, today, tone, UNIT_PRICE_DIGITS } from '../lib/format'
import { OperationForm } from './Forms'
import { OperationCategoryLabel } from './CategorySplits'
import { Confirm, Modal } from './Ui'

/** Text of an operation in lists: its payee, or its comment when it has none. */
export const operationText = (o: Pick<Operation, 'payee' | 'comment'>) => o.payee || o.comment

/**
 * Operations table with edit / delete (linked operations follow). The balance after each operation is shown
 * when the API gives it (current and savings accounts); operations dated after today are marked as planned.
 */
export function OperationTable({ ops, positions, showAccount = true }: { ops: Operation[]; positions: Position[]; showAccount?: boolean }) {
  const app = useApp()
  const { t } = useTranslation()
  const [editing, setEditing] = useState<Operation | null>(null)
  const [deleting, setDeleting] = useState<Operation | null>(null)
  const del = useWrite((id: number) => api('DELETE', `/operations/${id}`))
  if (ops.length === 0) return <div className="empty">{t('ops.empty')}</div>
  // The category column shows when one of the listed operations can be categorised.
  const categorised = new Set(positions.filter((p) => p.categoriesEnabled).map((p) => p.positionId))
  const showCategory = ops.some((o) => categorised.has(o.positionId) || (o.splits?.length ?? 0) > 0)
  const showBalance = ops.some((o) => o.balance != null)
  const showQuantity = ops.some((o) => o.quantity != null || o.unitPrice != null)
  const day = today()
  return (
    <>
      <table className="data num">
        <thead>
          <tr>
            <th>{t('app.date')}</th><th className="left">{t('ops.type')}</th>{showAccount && <th className="left">{t('ops.position')}</th>}
            <th>{t('ops.amount')}</th>{showBalance && <th>{t('ops.runningBalance')}</th>}{showQuantity && <th>{t('ops.quantity')}</th>}{showCategory && <th className="left">{t('cat.category')}</th>}<th className="left">{t(ops.some((o) => o.payee) ? 'ops.payeeOrComment' : 'app.comment')}</th><th><span className="sr-only">{t('app.actions')}</span></th>
          </tr>
        </thead>
        <tbody>
          {ops.map((o) => {
            const write = app.canWrite(o.accountId)
            return (
              <tr key={o.operationId} className={o.operationDate > day ? 'planned' : undefined}>
                <td>{app.fmt.date(o.operationDate, 'short')}{o.operationDate > day && <span className="sub">{t('ops.planned')}</span>}{o.valueDate !== o.operationDate && <span className="sub">{t('ops.valueDate')} {app.fmt.date(o.valueDate, 'short')}</span>}</td>
                <td className="left">{app.label(app.byCode('OPERATION_TYPE', o.operationTypeCode))}{o.transferId && <span className="sub">↔ {t('ops.linked')}</span>}</td>
                {showAccount && <td className="left">{o.accountName} › {o.assetCode}</td>}
                <td className={o.operationTypeCode === 'VALUATION' ? '' : tone(o.amount)} style={{ fontWeight: 500 }}>
                  {o.operationTypeCode === 'VALUATION' ? app.fmt.money(o.amount, undefined, OP_DIGITS) : app.fmt.signedMoney(o.amount, undefined, OP_DIGITS)}
                </td>
                {showBalance && <td className={num(o.balance) < 0 ? 'loss' : 'muted'}>{o.balance != null ? app.fmt.money(o.balance, undefined, OP_DIGITS) : ''}</td>}
                {showQuantity && <td className="muted">{o.quantity != null ? app.fmt.number(o.quantity, 8) : ''}{o.unitPrice != null && <span className="sub">@ {app.fmt.number(o.unitPrice, UNIT_PRICE_DIGITS)}</span>}</td>}
                {showCategory && <td className="left"><OperationCategoryLabel op={o} /></td>}
                <td className="left muted" style={{ maxWidth: 260 }} title={o.payee && o.comment ? o.comment : undefined}>{operationText(o)}{o.source === 'IMPORT' && <span className="sub">{o.sourceFile}</span>}</td>
                <td style={{ whiteSpace: 'nowrap' }}>
                  {write && <button className="btn ghost small" onClick={() => setEditing(o)}>{t('app.edit')}</button>}
                  {write && <button className="btn ghost small danger" onClick={() => setDeleting(o)}>{t('app.delete')}</button>}
                </td>
              </tr>
            )
          })}
        </tbody>
      </table>
      <Modal title={t('ops.edit')} open={editing != null} onClose={() => setEditing(null)}>
        {editing && <OperationForm positions={positions} operation={editing} onDone={() => setEditing(null)} />}
      </Modal>
      {deleting && (
        <Confirm text={t('app.confirmDelete', { name: `${app.label(app.byCode('OPERATION_TYPE', deleting.operationTypeCode))} ${app.fmt.money(Math.abs(num(deleting.amount)), undefined, OP_DIGITS)}` })}
          onClose={() => setDeleting(null)} onConfirm={() => del.mutate(deleting.operationId)} />
      )}
    </>
  )
}
