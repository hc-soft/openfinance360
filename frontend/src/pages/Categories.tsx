import { useState } from 'react'
import { useTranslation } from 'react-i18next'
import { api } from '../api/client'
import { useWrite } from '../api/hooks'
import type { CategoryKind, OperationCategory } from '../api/types'
import { CategoryOptions, useOperationCategories } from '../components/CategorySplits'
import { ErrorBox, Field, FormActions, Modal } from '../components/Ui'
import { useApp } from '../lib/app'
import { Button, IconButton } from '../components/Button'
import { Icon } from '../components/Icons'

interface Draft { categoryId?: number; name: string; kind: CategoryKind; parentId: number | null; familyId: number | null; sortOrder: number; active: boolean; comment: string }

/**
 * Operation categories (budget): Income / Expense > Category > Subcategory, each with an optional
 * expense family (a subcategory without one takes its category's). Import from a QIF list (Money).
 * Shown as a tab of Lists.
 */
export default function Categories() {
  const app = useApp()
  const { t } = useTranslation()
  const { list } = useOperationCategories()
  const write = app.permissions?.role !== 'READER'
  const families = (app.lists.EXPENSE_FAMILY ?? []).filter((f) => f.active)
  const [editing, setEditing] = useState<Draft | null>(null)
  const [deleting, setDeleting] = useState<OperationCategory | null>(null)
  const [replaceWith, setReplaceWith] = useState<string>('')
  const [imported, setImported] = useState<{ created: number; existing: number; hidden?: number } | null>(null)
  const [includeHidden, setIncludeHidden] = useState(false)
  const [clearing, setClearing] = useState(false)
  const [cleared, setCleared] = useState<{ categories: number; operations: number } | null>(null)
  const admin = app.permissions?.role === 'ADMIN'
  const clearAll = useWrite(() => api<{ categories: number; operations: number }>('DELETE', '/categories?confirm=true'), (r) => { setClearing(false); setImported(null); setCleared(r) })
  const save = useWrite(() => {
    const d = editing!
    const body = { name: d.name, kind: d.kind, parentId: d.parentId, familyId: d.familyId, sortOrder: d.sortOrder, active: d.active, comment: d.comment || null }
    return d.categoryId ? api('PUT', `/categories/${d.categoryId}`, body) : api('POST', '/categories', body)
  }, () => setEditing(null))
  const del = useWrite(() => {
    const p = new URLSearchParams()
    if (replaceWith === 'NONE') p.set('uncategorise', 'true')
    else if (replaceWith) p.set('replaceWith', replaceWith)
    return api('DELETE', `/categories/${deleting!.categoryId}${p.size ? `?${p}` : ''}`)
  }, () => { setDeleting(null); setReplaceWith('') })
  const importQif = useWrite((file: File) => {
    const fd = new FormData()
    fd.append('file', file)
    return api<{ created: number; existing: number; hidden?: number }>('POST', `/categories/import?includeHidden=${includeHidden}`, fd)
  }, (r) => { setCleared(null); setImported(r) })
  const blank = (kind: CategoryKind, parent?: OperationCategory): Draft => ({
    name: '', kind, parentId: parent?.categoryId ?? null, familyId: null, active: true, comment: '',
    sortOrder: (list.filter((c) => c.kind === kind && c.parentId === (parent?.categoryId ?? null)).length + 1) * 10,
  })
  const edit = (c: OperationCategory): Draft => ({
    categoryId: c.categoryId, name: c.name, kind: c.kind, parentId: c.parentId, familyId: c.familyId, sortOrder: c.sortOrder, active: c.active, comment: c.comment ?? '',
  })
  const parent = editing?.parentId != null ? list.find((c) => c.categoryId === editing.parentId) : undefined
  const subsOfDeleted = deleting ? list.filter((c) => c.parentId === deleting.categoryId) : []
  const usedByDeleted = deleting ? deleting.usage + subsOfDeleted.reduce((a, c) => a + c.usage, 0) : 0

  const row = (c: OperationCategory, sub: boolean) => (
    <tr key={c.categoryId} style={c.active ? undefined : { opacity: 0.55 }}>
      <td className="left name" style={sub ? { paddingLeft: 36 } : { fontWeight: 600 }}>{c.name}</td>
      <td className="left">
        {c.familyId ? app.label(c.familyId) : c.effectiveFamilyId ? <span className="muted" title={t('cat.inherited')}>{app.label(c.effectiveFamilyId)} ↑</span> : <span className="muted">—</span>}
      </td>
      <td className="num muted">{c.usage || ''}</td>
      <td>{c.active ? '✓' : ''}</td>
      <td style={{ whiteSpace: 'nowrap' }}>{write && <>
        {!sub && <IconButton icon="plus" label={t('cat.subcategory')} onClick={() => setEditing(blank(c.kind, c))} />}
        <IconButton icon="edit" label={t('app.edit')} onClick={() => setEditing(edit(c))} />
        <IconButton icon="trash" label={t('app.delete')} danger onClick={() => setDeleting(c)} />
      </>}</td>
    </tr>
  )

  return (
    <>
      <div className="page-head sub">
        <h2>{t('lists.OPERATION_CATEGORIES')}</h2>
        <div className="row" style={{ flex: '0 1 auto', alignItems: 'center', gap: 8 }}>
          {admin && list.length > 0 && <Button icon="trash" danger onClick={() => setClearing(true)}>{t('cat.deleteAll')}</Button>}
          {write && (
            <label className="btn" title={t('cat.importHint')}>
              <Icon.upload />{t('cat.importQif')}
              <input type="file" accept=".qif,.csv,.txt" hidden onChange={(e) => { const f = e.target.files?.[0]; if (f) importQif.mutate(f); e.target.value = '' }} />
            </label>
          )}
        </div>
      </div>
      <p className="muted" style={{ marginTop: 0 }}>{t('cat.intro')}</p>
      {write && (
        <label className="check small muted" style={{ marginBottom: 8 }}>
          <input type="checkbox" checked={includeHidden} onChange={(e) => setIncludeHidden(e.target.checked)} />{t('cat.includeHidden')}
        </label>
      )}
      <ErrorBox error={importQif.error ?? del.error ?? clearAll.error} />
      {imported && <p className="alert">{t('cat.imported', { created: imported.created, existing: imported.existing })}{imported.hidden ? ` ${t('cat.hiddenSkipped', { count: imported.hidden })}` : ''}</p>}
      {cleared && <p className="alert">{t('cat.deletedAll', { categories: cleared.categories, operations: cleared.operations })}</p>}
      {(['EXPENSE', 'INCOME'] as const).map((kind) => {
        const tops = list.filter((c) => c.kind === kind && c.parentId == null)
        return (
          <section key={kind} className="card flush" aria-labelledby={`cat-${kind}`}>
            <div className="card-head" style={{ padding: '14px 20px 0' }}>
              <h2 id={`cat-${kind}`}>{t(`cat.${kind}`)}</h2>
              {write && <Button icon="plus" small onClick={() => setEditing(blank(kind))}>{t('cat.new')}</Button>}
            </div>
            {tops.length === 0 ? <div className="empty">{t('cat.empty')}</div> : (
              <div className="table-scroll">
                <table className="data">
                  <thead><tr><th className="left">{t('cat.name')}</th><th className="left">{t('cat.family')}</th><th>{t('cat.usage')}</th><th>{t('app.active')}</th><th><span className="sr-only">{t('app.actions')}</span></th></tr></thead>
                  <tbody>{tops.flatMap((c) => [row(c, false), ...list.filter((s) => s.parentId === c.categoryId).map((s) => row(s, true))])}</tbody>
                </table>
              </div>
            )}
          </section>
        )
      })}
      <Modal title={editing?.categoryId ? t('cat.edit') : editing?.parentId ? t('cat.newSub') : t('cat.new')} open={editing != null} onClose={() => setEditing(null)}>
        {editing && (
          <form className="form" onSubmit={(e) => { e.preventDefault(); save.mutate(undefined) }}>
            <ErrorBox error={save.error} />
            <div className="row">
              <Field label={t('cat.name')} hint={t('cat.nameHint')}><input required maxLength={120} pattern="[^:]+" value={editing.name} onChange={(e) => setEditing({ ...editing, name: e.target.value })} /></Field>
              <Field label={t('cat.parent')}>
                <select value={editing.parentId ?? ''} onChange={(e) => {
                  const id = e.target.value ? Number(e.target.value) : null
                  setEditing({ ...editing, parentId: id, kind: list.find((c) => c.categoryId === id)?.kind ?? editing.kind })
                }}>
                  <option value="">{t('cat.topLevel')}</option>
                  {list.filter((c) => c.parentId == null && c.categoryId !== editing.categoryId).map((c) => <option key={c.categoryId} value={c.categoryId}>{t(`cat.${c.kind}`)} › {c.name}</option>)}
                </select>
              </Field>
            </div>
            <div className="row">
              <Field label={t('cat.kind')}>
                <select disabled={editing.parentId != null} value={parent?.kind ?? editing.kind} onChange={(e) => setEditing({ ...editing, kind: e.target.value as CategoryKind })}>
                  <option value="EXPENSE">{t('cat.EXPENSE')}</option>
                  <option value="INCOME">{t('cat.INCOME')}</option>
                </select>
              </Field>
              <Field label={t('cat.family')} hint={parent?.effectiveFamilyId ? t('cat.familyInherits', { family: app.label(parent.effectiveFamilyId) }) : undefined}>
                <select value={editing.familyId ?? ''} onChange={(e) => setEditing({ ...editing, familyId: e.target.value ? Number(e.target.value) : null })}>
                  <option value="">—</option>
                  {families.map((f) => <option key={f.listValueId} value={f.listValueId}>{app.label(f)}</option>)}
                </select>
              </Field>
              <Field label={t('lists.order')}><input type="number" value={editing.sortOrder} onChange={(e) => setEditing({ ...editing, sortOrder: Number(e.target.value) })} /></Field>
            </div>
            <Field label={t('app.comment')}><input value={editing.comment} onChange={(e) => setEditing({ ...editing, comment: e.target.value })} /></Field>
            <label className="check"><input type="checkbox" checked={editing.active} onChange={(e) => setEditing({ ...editing, active: e.target.checked })} />{t('app.active')}</label>
            <FormActions busy={save.isPending} />
          </form>
        )}
      </Modal>
      <Modal title={t('cat.deleteAll')} open={clearing} onClose={() => setClearing(false)}>
        <div className="form">
          <ErrorBox error={clearAll.error} />
          <p style={{ margin: 0 }}>{t('cat.deleteAllText', { count: list.length, lines: list.reduce((a, c) => a + c.usage, 0) })}</p>
          <div className="form-actions">
            <Button icon="close" type="button" onClick={() => setClearing(false)}>{t('app.cancel')}</Button>
            <Button icon="trash" primary danger disabled={clearAll.isPending} onClick={() => clearAll.mutate(undefined)}>{t('cat.deleteAllConfirm', { count: list.length })}</Button>
          </div>
        </div>
      </Modal>
      <Modal title={t('app.delete')} open={deleting != null} onClose={() => setDeleting(null)}>
        {deleting && (
          <form className="form" onSubmit={(e) => { e.preventDefault(); del.mutate(undefined) }}>
            <ErrorBox error={del.error} />
            <p style={{ margin: 0 }}>{t('cat.confirmDelete', { name: deleting.name, count: subsOfDeleted.length })}</p>
            {usedByDeleted > 0 && (
              <Field label={t('cat.replaceWith', { count: usedByDeleted })}>
                <select required value={replaceWith} onChange={(e) => setReplaceWith(e.target.value)}>
                  <option value="">—</option>
                  <option value="NONE">{t('cat.none')}</option>
                  <CategoryOptions categories={list.filter((c) => c.categoryId !== deleting.categoryId && c.parentId !== deleting.categoryId)} />
                </select>
              </Field>
            )}
            <div className="form-actions"><Button icon="close" type="button" onClick={() => setDeleting(null)}>{t('app.cancel')}</Button><Button icon="trash" primary danger disabled={del.isPending}>{t('app.delete')}</Button></div>
          </form>
        )}
      </Modal>
    </>
  )
}
