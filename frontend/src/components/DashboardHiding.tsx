import { createContext, useContext, useMemo, useState, type ReactNode } from 'react'
import { useTranslation } from 'react-i18next'
import { PERIODS, type GlobalDashboard, type WealthView } from '../api/types'
import { useApp } from '../lib/app'
import { num } from '../lib/format'
import { Button, IconButton } from './Button'
import { Icon } from './Icons'
import { usePeriodLabel } from './Layout'
import { Modal } from './Ui'

/** Key of a row inside a block, e.g. `allocationAccount/PEA`. The key of a block is its id alone. */
export const rowKey = (block: string, row: string | number) => `${block}/${row}`

interface Hiding {
  hidden: ReadonlySet<string>
  hide: (key: string) => void
  /** Shows these keys again; everything without argument. */ show: (keys?: string[]) => void
}
const HidingContext = createContext<Hiding | null>(null)

/** Hidden blocks and rows around a widget; null outside the dashboard, where nothing can be hidden. */
export const useHiding = () => useContext(HidingContext)
export const HidingProvider = ({ value, children }: { value: Hiding; children: ReactNode }) => <HidingContext value={value}>{children}</HidingContext>

function read(storageKey: string): Set<string> {
  try {
    const saved = JSON.parse(localStorage.getItem(storageKey) ?? '[]')
    return new Set(Array.isArray(saved) ? saved.filter((x): x is string => typeof x === 'string') : [])
  } catch {
    return new Set()
  }
}

/** What is hidden on one dashboard (null: the default one) of a workspace, kept in the browser. New blocks and rows show by default. */
export function useDashboardHiding(workspaceId: number | null, dashboardId: number | null): Hiding {
  const storageKey = `of360.dashHidden.${workspaceId}.${dashboardId ?? 'default'}`
  const [version, setVersion] = useState(0)
  return useMemo(() => {
    const hidden = read(storageKey)
    const save = (keys: string[]) => {
      if (keys.length) localStorage.setItem(storageKey, JSON.stringify(keys))
      else localStorage.removeItem(storageKey)
      setVersion((v) => v + 1)
    }
    return {
      hidden,
      hide: (key) => save([...new Set([...hidden, key])]),
      show: (keys) => save(keys ? [...hidden].filter((k) => !keys.includes(k)) : []),
    }
  }, [storageKey, version])
}

/** Crossed-out eye that hides a block (in its header) or a row (`row`: shows when the row is hovered or focused). */
export function HideButton({ id, label, row }: { id: string; label: string; row?: boolean }) {
  const { t } = useTranslation()
  const hiding = useHiding()
  if (!hiding) return null
  const button = <IconButton icon="eyeOff" label={t('hiding.hide', { name: label })} onClick={(e) => { e.stopPropagation(); hiding.hide(id) }} />
  return row ? <span className="hide-row">{button}</span> : button
}

/** Under a block with hidden rows: how many, and a button to show them again. */
export function HiddenRows({ keys }: { keys: string[] }) {
  const { t } = useTranslation()
  const hiding = useHiding()
  const mine = keys.filter((k) => hiding?.hidden.has(k))
  if (!hiding || mine.length === 0) return null
  return (
    <p className="hidden-rows small muted">
      {t('hiding.rows', { count: mine.length })}
      <Button icon="eye" type="button" ghost small onClick={() => hiding.show(mine)}>{t('hiding.showRows')}</Button>
    </p>
  )
}

export interface DashboardBlock { id: string; label: string; rows: { key: string; label: string }[] }

/** Blocks of the default dashboard, in the order of the page. */
export const DEFAULT_BLOCKS = ['keyFigures', 'valueChart', 'gainByClass', 'gainsTable', 'allocationClass', 'positionsValue', 'realEstate', 'allocationAccount', 'allocationCategory', 'positionsGain']

/** The blocks `ids` with the rows they have for these figures; `view` is the view actually shown. */
export function useDashboardBlocks(d: GlobalDashboard | undefined, view: WealthView, ids: string[]): DashboardBlock[] {
  const { t } = useTranslation()
  const app = useApp()
  const period = usePeriodLabel(true)
  if (!d) return []
  const nw = view === 'FINANCIAL' ? undefined : d.netWorth
  const positions = d.positions.map((p) => ({ id: p.positionId, label: `${p.accountName} › ${p.assetName}` }))
  const dims = (app.lists.TAG_DIMENSION ?? []).filter((x) => x.active)
  const rows: Record<string, { id: string | number; label: string }[]> = {
    keyFigures: [
      { id: 'value', label: nw ? t(`dash.views.${view}`) : t('dash.totalValue') },
      ...(nw ? [{ id: 'financial', label: t('dash.financialWealth') }] : []),
      { id: 'netDeposits', label: t('dash.netDeposits') },
      { id: 'periodGain', label: t('dash.gainPeriod', { period }) },
      { id: 'twr', label: t('dash.twr', { period }) },
      { id: 'totalGain', label: t('dash.totalGain') },
      ...(num(d.summary.estimatedInterest) > 0 ? [{ id: 'interest', label: t('dash.interest') }] : []),
    ],
    gainsTable: PERIODS.map((p) => ({ id: p, label: t(`period.long.${p}`).replace(/^./, (c) => c.toUpperCase()) })),
    allocationClass: (nw ? nw.allocationByClass : d.allocationByClass).map((a) => ({ id: a.key, label: a.key === 'PROPERTIES' ? t('dash.properties') : app.label(a.id) || a.key })),
    allocationAccount: d.allocationByAccount.map((a) => ({ id: a.key, label: a.key })),
    allocationCategory: dims.flatMap((dim) => (d.allocationByCategory?.find((c) => c.dimensionId === dim.listValueId)?.items ?? [])
      .map((a) => ({ id: `${dim.listValueId}/${a.key}`, label: `${app.label(dim)} · ${a.id != null ? app.label(a.id) : t('dash.untagged')}` }))),
    positionsValue: positions,
    positionsGain: positions,
    realEstate: [...(nw?.properties ?? []).map((p) => ({ id: `p${p.id}`, label: p.name })), ...(nw?.loans ?? []).map((l) => ({ id: `l${l.id}`, label: l.name }))],
  }
  return [...new Set(ids)]
    .filter((id) => id !== 'realEstate' || (nw?.included && rows.realEstate.length > 0))
    .map((id) => ({
      id,
      label: id === 'realEstate' ? t('dash.realEstateAndLoans') : t(`custom.widget.${id}`),
      rows: (rows[id] ?? []).map((r) => ({ key: rowKey(id, r.id), label: r.label })),
    }))
}

/** "Display" button: every block and row of the dashboard with a checkbox, applied at once. */
export function HidingPicker({ blocks, hiding }: { blocks: DashboardBlock[]; hiding: Hiding }) {
  const { t } = useTranslation()
  const [open, setOpen] = useState(false)
  const [unfolded, setUnfolded] = useState<string[]>([])
  const { hidden, hide, show } = hiding
  const count = blocks.reduce((n, b) => n + (hidden.has(b.id) ? 1 : b.rows.filter((r) => hidden.has(r.key)).length), 0)
  const toggle = (key: string) => (hidden.has(key) ? show([key]) : hide(key))
  return (
    <>
      <Button icon="checkAll" type="button" title={t('hiding.title')} disabled={blocks.length === 0} onClick={() => setOpen(true)}>
        {count > 0 ? t('hiding.buttonCount', { count }) : t('hiding.button')}
      </Button>
      <Modal title={t('hiding.title')} open={open} onClose={() => setOpen(false)}>
        <p className="small muted" style={{ marginTop: 0 }}>{t('hiding.hint')}</p>
        <ul className="dash-items hiding-list">
          {blocks.map((b) => {
            const off = hidden.has(b.id)
            const shown = b.rows.filter((r) => !hidden.has(r.key)).length
            const isOpen = unfolded.includes(b.id)
            return (
              <li key={b.id}>
                <div className="hiding-block">
                  <label className="check"><input type="checkbox" checked={!off} onChange={() => toggle(b.id)} />{b.label}</label>
                  {b.rows.length > 0 && (
                    <button type="button" className="btn ghost small" aria-expanded={isOpen} aria-label={t('hiding.rowsOf', { name: b.label, shown, total: b.rows.length })}
                      onClick={() => setUnfolded(isOpen ? unfolded.filter((x) => x !== b.id) : [...unfolded, b.id])}>
                      <span className="num">{shown}/{b.rows.length}</span><Icon.chevron />
                    </button>
                  )}
                </div>
                {isOpen && (
                  <div role="group" aria-label={b.label} className="hiding-rows">
                    {b.rows.map((r) => (
                      <label key={r.key} className="check"><input type="checkbox" disabled={off} checked={!hidden.has(r.key)} onChange={() => toggle(r.key)} />{r.label}</label>
                    ))}
                  </div>
                )}
              </li>
            )
          })}
        </ul>
        <Button icon="reset" type="button" disabled={hidden.size === 0} onClick={() => show()}>{t('hiding.showAll')}</Button>
      </Modal>
    </>
  )
}
