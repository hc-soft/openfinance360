import { useState } from 'react'
import { useTranslation } from 'react-i18next'
import { api } from '../api/client'
import { useWrite } from '../api/hooks'
import type { Operation, Position } from '../api/types'
import { useApp } from '../lib/app'
import { num, OP_DIGITS, today, tone, UNIT_PRICE_DIGITS } from '../lib/format'
import { OperationForm } from './Forms'
import { OperationCategoryLabel } from './CategorySplits'
import { OperationTypeIcon } from './OperationTypeIcon'
import { Confirm, Modal } from './Ui'
import { IconButton } from './Button'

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
  // The payee and category columns show when one of the listed operations can have them.
  const categorised = new Set(positions.filter((p) => p.categoriesEnabled).map((p) => p.positionId))
  const showCategory = ops.some((o) => categorised.has(o.positionId) || (o.splits?.length ?? 0) > 0)
  const showPayee = showCategory || ops.some((o) => o.payee)
  const showBalance = ops.some((o) => o.balance != null)
  const showQuantity = ops.some((o) => o.quantity != null || o.unitPrice != null)
  const day = today()
  return (
    <>
      <div className="table-scroll">
        <table className="data num">
          <thead>
            <tr>
              <th>{t('app.date')}</th><th className="left">{t('ops.type')}</th>{showAccount && <th className="left">{t('ops.position')}</th>}
              {showPayee && <th className="left">{t('ops.payee')}</th>}{showCategory && <th className="left">{t('cat.category')}</th>}<th className="left">{t('app.comment')}</th>
              {showQuantity && <th>{t('ops.quantity')}</th>}<th>{t('ops.amount')}</th>{showBalance && <th>{t('ops.runningBalance')}</th>}<th><span className="sr-only">{t('app.actions')}</span></th>
            </tr>
          </thead>
          <tbody>
            {ops.map((o) => {
              const write = app.canWrite(o.accountId)
              return (
                <tr key={o.operationId} className={o.operationDate > day ? 'planned' : undefined}>
                  <td>{app.fmt.date(o.operationDate, 'short')}{o.operationDate > day && <span className="sub">{t('ops.planned')}</span>}{o.valueDate !== o.operationDate && <span className="sub">{t('ops.valueDate')} {app.fmt.date(o.valueDate, 'short')}</span>}</td>
                  <td className="left"><OperationTypeIcon op={o} /></td>
                  {showAccount && <td className="left">{o.accountName} › {o.assetCode}</td>}
                  {showPayee && <td className="left op-text">{o.payee}</td>}
                  {showCategory && <td className="left"><OperationCategoryLabel op={o} /></td>}
                  <td className="left muted op-text">{o.comment}{o.source === 'IMPORT' && <span className="sub">{o.sourceFile}</span>}</td>
                  {showQuantity && <td className="muted">{o.quantity != null ? app.fmt.number(o.quantity, 8) : ''}{o.unitPrice != null && <span className="sub">@ {app.fmt.number(o.unitPrice, UNIT_PRICE_DIGITS)}</span>}</td>}
                  <td className={`op-money ${o.operationTypeCode === 'VALUATION' ? '' : tone(o.amount)}`}>
                    {o.operationTypeCode === 'VALUATION' ? app.fmt.money(o.amount, undefined, OP_DIGITS) : app.fmt.signedMoney(o.amount, undefined, OP_DIGITS)}
                  </td>
                  {showBalance && <td className={`op-money ${num(o.balance) < 0 ? 'overdrawn' : 'muted'}`}>{o.balance != null ? app.fmt.money(o.balance, undefined, OP_DIGITS) : ''}</td>}
                  <td style={{ whiteSpace: 'nowrap' }}>
                    {write && <IconButton icon="edit" label={t('app.edit')} onClick={() => setEditing(o)} />}
                    {write && <IconButton icon="trash" label={t('app.delete')} danger onClick={() => setDeleting(o)} />}
                  </td>
                </tr>
              )
            })}
          </tbody>
        </table>
      </div>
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
