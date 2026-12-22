import type { ReactNode } from 'react'
import { useTranslation } from 'react-i18next'
import type { Operation } from '../api/types'
import { useApp } from '../lib/app'
import { P, S } from './Icons'

const arrowIn = <path {...P} strokeWidth={2.2} d="M9 3v11.5M4 9.5l5 5 5-5" />
const arrowOut = <path {...P} strokeWidth={2.2} d="M9 15V3.5M4 8.5l5-5 5 5" />

/** One drawing per system operation type (18 px); its badge's shape and colour are in styles.css (.op-badge). */
const TYPE_ICONS: Record<string, ReactNode> = {
  DEPOSIT: arrowIn,
  WITHDRAWAL: arrowOut,
  TRANSFER: <path {...P} strokeWidth={1.8} d="M3 6h11l-3-3M15 12H4l3 3" />,
  BUY: <><path {...P} d="M1.5 3h2l2 8.5h8l1.8-6H4.3" /><circle {...P} cx="6.5" cy="14.5" r="1.1" /><circle {...P} cx="12.5" cy="14.5" r="1.1" /></>,
  SELL: <><path {...P} d="M2.5 3.5h5l7.5 7.5-4.5 4.5L3 8V3.5z" /><circle cx="5.7" cy="6.2" r="1" fill="currentColor" /></>,
  INTEREST: <><path {...P} d="M14 4 4 14" /><circle {...P} cx="5" cy="5" r="2.2" /><circle {...P} cx="13" cy="13" r="2.2" /></>,
  DIVIDEND: <><ellipse {...P} cx="9" cy="4.5" rx="6" ry="2.3" /><path {...P} d="M3 4.5V9c0 1.3 2.7 2.3 6 2.3s6-1 6-2.3V4.5M3 9v4.5c0 1.3 2.7 2.3 6 2.3s6-1 6-2.3V9" /></>,
  FEE: <path {...P} d="M4 2.5h10v13l-2-1.4-1.5 1.4L9 14.1l-1.5 1.4L6 14.1l-2 1.4zM6.8 6h4.4M6.8 9.2h4.4" />,
  TAX: <path {...P} d="M2.5 7 9 3l6.5 4zM4.5 7v6M9 7v6M13.5 7v6M2.5 15.5h13" />,
  CAPITAL_GAIN: <path {...P} d="M2.5 13.5 7 8.5l3 2.5 5.5-6.5M11 4.5h4.5V9" />,
  VALUATION: <><circle {...P} cx="9" cy="9" r="6.5" /><path {...P} d="M6 7.3h6M6 10.7h6" /></>,
  ADJUSTMENT: <><path {...P} d="M2.5 5.5h5M11.5 5.5h4M2.5 12.5h3M9.5 12.5h6" /><circle {...P} cx="9.5" cy="5.5" r="2" /><circle {...P} cx="7.5" cy="12.5" r="2" /></>,
}
const other = <><circle {...P} cx="9" cy="9" r="6.5" /><circle cx="9" cy="9" r="1.4" fill="currentColor" /></>

/** Type of an operation as an icon; its name (and "linked operation") is the tooltip and the accessible label. */
export function OperationTypeIcon({ op }: { op: Pick<Operation, 'operationTypeCode' | 'transferId'> }) {
  const app = useApp()
  const { t } = useTranslation()
  const type = app.byCode('OPERATION_TYPE', op.operationTypeCode)
  // A type added in Lists has no drawing of its own: the arrow of its direction, else a neutral one.
  const direction = type?.attributes?.direction
  const drawing = TYPE_ICONS[op.operationTypeCode] ?? (direction === 'IN' ? arrowIn : direction === 'OUT' ? arrowOut : other)
  const color = TYPE_ICONS[op.operationTypeCode] ? op.operationTypeCode : direction === 'IN' ? 'DEPOSIT' : direction === 'OUT' ? 'WITHDRAWAL' : undefined
  const name = [type ? app.label(type) : op.operationTypeCode, op.transferId && t('ops.linked')].filter(Boolean).join(' · ')
  return (
    <span className="op-type" role="img" aria-label={name} title={name}>
      <span className="op-badge" data-type={color}><S>{drawing}</S></span>{op.transferId && op.operationTypeCode !== 'TRANSFER' && <span aria-hidden="true">↔</span>}
    </span>
  )
}
