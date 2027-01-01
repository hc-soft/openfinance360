import { useState } from 'react'
import { useTranslation } from 'react-i18next'
import { useNavigate, useParams } from 'react-router'
import { api } from '../api/client'
import { useGet, useWrite } from '../api/hooks'
import type { Currency, ListValue } from '../api/types'
import { ErrorBox, Field, FormActions, Modal, Tabs } from '../components/Ui'
import { LANGUAGES } from '../i18n'
import { useApp } from '../lib/app'
import AssetTypes from './AssetTypes'
import Categories from './Categories'
import { Button, IconButton } from '../components/Button'

const TABS = ['ACCOUNT_TYPE', 'ASSET_CLASS', 'ASSET_TYPES', 'FAMILY', 'TAG_DIMENSION', 'TAG', 'OPERATION_TYPE', 'OPERATION_CATEGORIES', 'EXPENSE_FAMILY', 'CURRENCY'] as const
type Tab = (typeof TABS)[number]
/** Address of a tab: /lists/asset-types, /lists/categories, /lists/account-type… */
const slug = (x: Tab) => (x === 'OPERATION_CATEGORIES' ? 'categories' : x.toLowerCase().replaceAll('_', '-'))

export default function Lists() {
  const app = useApp()
  const { t } = useTranslation()
  const nav = useNavigate()
  const { tab } = useParams()
  const type = TABS.find((x) => slug(x) === tab) ?? 'ACCOUNT_TYPE'
  const admin = app.permissions?.role === 'ADMIN'
  return (
    <>
      <header className="page-head"><h1>{t('lists.title')}</h1></header>
      <Tabs label={t('lists.title')} value={type} onChange={(x) => nav(`/lists/${slug(x)}`)} tabs={TABS.map((x) => ({ id: x, label: t(`lists.${x}`) }))} />
      {type === 'CURRENCY' ? <Currencies admin={admin} />
        : type === 'ASSET_TYPES' ? <AssetTypes />
          : type === 'OPERATION_CATEGORIES' ? <Categories />
            : <ListEditor key={type} type={type} admin={admin} />}
    </>
  )
}

function ListEditor({ type, admin }: { type: string; admin: boolean }) {
  const app = useApp()
  const { t } = useTranslation()
  const [editing, setEditing] = useState<Partial<ListValue> | null>(null)
  const values = app.lists[type] ?? []
  const isTag = type === 'TAG'
  const dimensions = app.lists.TAG_DIMENSION ?? []
  const save = useWrite(() => {
    const v = editing!
    const body = { code: v.code, sortOrder: v.sortOrder ?? 0, active: v.active ?? true, attributes: v.attributes ?? {}, labels: v.labels ?? {}, parentId: v.parentId ?? null }
    return v.listValueId ? api('PUT', `/lists/${type}/${v.listValueId}`, body) : api('POST', `/lists/${type}`, body)
  }, () => setEditing(null))
  const del = useWrite((id: number) => api('DELETE', `/lists/${type}/${id}`))
  return (
    <section className="card flush">
      <ErrorBox error={del.error} />
      <div className="table-scroll">
        <table className="data">
          <thead><tr><th>{t('app.code')}</th>{isTag && <th className="left">{t('lists.dimension')}</th>}{LANGUAGES.map((l) => <th key={l} className="left">{t(`lang.${l}`)}</th>)}{type === 'ASSET_CLASS' && <th>{t('assets.unitLinked')}</th>}{type === 'ACCOUNT_TYPE' && <th>{t('cat.title')}</th>}<th>{t('app.active')}</th><th /></tr></thead>
          <tbody>
            {(isTag ? sortByDimension(values, dimensions) : values).map((v) => (
              <tr key={v.listValueId}>
                <td className="name" title={v.system ? t('lists.system') : undefined}>{v.code}</td>
                {isTag && <td className="left">{v.parentId ? app.label(v.parentId) : '—'}</td>}
                {LANGUAGES.map((l) => <td key={l} className="left">{v.labels[l] ?? ''}</td>)}
                {type === 'ASSET_CLASS' && <td>{v.attributes.unit_linked ? '✓' : ''}</td>}
                {type === 'ACCOUNT_TYPE' && <td>{v.attributes.categories ? '✓' : ''}</td>}
                <td>{v.active ? '✓' : ''}</td>
                <td style={{ whiteSpace: 'nowrap' }}>{admin && <>
                  <IconButton icon="edit" label={t('app.edit')} onClick={() => setEditing(v)} />
                  {!v.system && <IconButton icon="trash" label={t('app.delete')} danger onClick={() => del.mutate(v.listValueId)} />}</>}
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
      {admin && <div style={{ padding: '12px 20px' }}><Button icon="plus" small onClick={() => setEditing({ code: '', labels: {}, attributes: {}, active: true, sortOrder: (values.length + 1) * 10, parentId: isTag ? dimensions[0]?.listValueId : null })}>{t('lists.new')}</Button></div>}
      <Modal title={t(`lists.${type}`)} open={editing != null} onClose={() => setEditing(null)}>
        {editing && (
          <form className="form" onSubmit={(e) => { e.preventDefault(); save.mutate(undefined) }}>
            <ErrorBox error={save.error} />
            <div className="row">
              <Field label={t('app.code')} hint={editing.system ? t('lists.system') : 'A-Z, 0-9, _'}>
                <input required pattern="[A-Z0-9_]+" disabled={editing.system} value={editing.code} onChange={(e) => setEditing({ ...editing, code: e.target.value.toUpperCase() })} />
              </Field>
              <Field label={t('lists.order')}><input type="number" value={editing.sortOrder ?? 0} onChange={(e) => setEditing({ ...editing, sortOrder: Number(e.target.value) })} /></Field>
            </div>
            {isTag && (
              <Field label={t('lists.dimension')}>
                <select required disabled={!!editing.listValueId} value={editing.parentId ?? ''} onChange={(e) => setEditing({ ...editing, parentId: Number(e.target.value) })}>
                  <option value="">—</option>
                  {dimensions.map((d) => <option key={d.listValueId} value={d.listValueId}>{app.label(d)}</option>)}
                </select>
              </Field>
            )}
            {LANGUAGES.map((l) => (
              <Field key={l} label={t('lists.label', { lang: t(`lang.${l}`) })}>
                <input value={editing.labels?.[l] ?? ''} onChange={(e) => setEditing({ ...editing, labels: { ...editing.labels, [l]: e.target.value } })} />
              </Field>
            ))}
            {type === 'ASSET_CLASS' && (
              <label className="check"><input type="checkbox" checked={!!editing.attributes?.unit_linked} onChange={(e) => setEditing({ ...editing, attributes: { ...editing.attributes, unit_linked: e.target.checked } })} />{t('assets.unitLinked')}</label>
            )}
            {type === 'ACCOUNT_TYPE' && (
              <label className="check"><input type="checkbox" checked={!!editing.attributes?.categories} onChange={(e) => setEditing({ ...editing, attributes: { ...editing.attributes, categories: e.target.checked } })} />{t('cat.accountTypeOption')}</label>
            )}
            <label className="check"><input type="checkbox" checked={editing.active ?? true} onChange={(e) => setEditing({ ...editing, active: e.target.checked })} />{t('app.active')}</label>
            <FormActions />
          </form>
        )}
      </Modal>
    </section>
  )
}

/** Category values grouped by category, in category order. */
function sortByDimension(values: ListValue[], dimensions: ListValue[]): ListValue[] {
  const rank = new Map(dimensions.map((d, i) => [d.listValueId, i]))
  return [...values].sort((a, b) => (rank.get(a.parentId ?? -1) ?? 1e9) - (rank.get(b.parentId ?? -1) ?? 1e9) || a.sortOrder - b.sortOrder)
}

function Currencies({ admin }: { admin: boolean }) {
  const { t } = useTranslation()
  const q = useGet<Currency[]>('/currencies')
  const [editing, setEditing] = useState<Partial<Currency> | null>(null)
  const save = useWrite(() => (editing!.currencyId ? api('PUT', `/currencies/${editing!.currencyId}`, editing) : api('POST', '/currencies', editing)), () => setEditing(null))
  return (
    <section className="card flush">
      <div className="table-scroll">
        <table className="data">
          <thead><tr><th>{t('app.code')}</th><th>{t('lists.symbol')}</th><th>{t('lists.decimals')}</th><th>{t('app.active')}</th><th /></tr></thead>
          <tbody>
            {(q.data ?? []).map((c) => (
              <tr key={c.currencyId}><td className="name">{c.code}</td><td>{c.symbol}</td><td>{c.decimals}</td><td>{c.active ? '✓' : ''}</td>
                <td>{admin && <IconButton icon="edit" label={t('app.edit')} onClick={() => setEditing(c)} />}</td></tr>
            ))}
          </tbody>
        </table>
      </div>
      {admin && <div style={{ padding: '12px 20px' }}><Button icon="plus" small onClick={() => setEditing({ code: '', symbol: '', decimals: 2, active: true })}>{t('lists.new')}</Button></div>}
      <Modal title={t('lists.CURRENCY')} open={editing != null} onClose={() => setEditing(null)}>
        {editing && (
          <form className="form" onSubmit={(e) => { e.preventDefault(); save.mutate(undefined) }}>
            <ErrorBox error={save.error} />
            <div className="row">
              <Field label={t('app.code')}><input required pattern="[A-Z]{3}" maxLength={3} disabled={!!editing.currencyId} value={editing.code} onChange={(e) => setEditing({ ...editing, code: e.target.value.toUpperCase() })} /></Field>
              <Field label={t('lists.symbol')}><input required value={editing.symbol} onChange={(e) => setEditing({ ...editing, symbol: e.target.value })} /></Field>
              <Field label={t('lists.decimals')}><input type="number" min="0" max="4" value={editing.decimals} onChange={(e) => setEditing({ ...editing, decimals: Number(e.target.value) })} /></Field>
            </div>
            <label className="check"><input type="checkbox" checked={editing.active ?? true} onChange={(e) => setEditing({ ...editing, active: e.target.checked })} />{t('app.active')}</label>
            <FormActions />
          </form>
        )}
      </Modal>
    </section>
  )
}
