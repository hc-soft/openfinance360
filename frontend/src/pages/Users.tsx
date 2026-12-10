import { useState } from 'react'
import { useTranslation } from 'react-i18next'
import { api } from '../api/client'
import { useGet, useWrite } from '../api/hooks'
import type { Holder, Member, Role } from '../api/types'
import { ErrorBox, Field, Modal } from '../components/Ui'
import { useApp } from '../lib/app'

export default function Users() {
  const app = useApp()
  const { t } = useTranslation()
  const members = useGet<Member[]>('/workspace/members')
  const holders = useGet<Holder[]>('/workspace/holders')
  const [invite, setInvite] = useState<{ email: string; name: string; role: Role } | null>(null)
  const [holder, setHolder] = useState<Partial<Holder> | null>(null)
  const add = useWrite(() => api('POST', '/workspace/members', invite), () => setInvite(null))
  const update = useWrite((m: { userId: number; role: Role; active: boolean }) => api('PUT', `/workspace/members/${m.userId}`, { role: m.role, active: m.active }))
  const saveHolder = useWrite(() => (holder!.holderId ? api('PUT', `/workspace/holders/${holder!.holderId}`, holder) : api('POST', '/workspace/holders', holder)), () => setHolder(null))
  const delHolder = useWrite((id: number) => api('DELETE', `/workspace/holders/${id}`))
  return (
    <>
      <header className="page-head">
        <h1>{t('users.title')}</h1>
        <button className="btn primary" onClick={() => setInvite({ email: '', name: '', role: 'USER' })}>{t('users.invite')}</button>
      </header>
      <ErrorBox error={update.error ?? delHolder.error} />
      <section className="card flush">
        <div className="card-head"><h2>{t('users.members')}</h2></div>
        <table className="data">
          <thead><tr><th>{t('app.name')}</th><th className="left">{t('users.email')}</th><th className="left">{t('users.role')}</th><th>{t('users.lastLogin')}</th><th /></tr></thead>
          <tbody>
            {(members.data ?? []).map((m) => (
              <tr key={m.userId} style={{ opacity: m.active ? 1 : 0.55 }}>
                <td className="name">{m.name}</td>
                <td className="left">{m.email}</td>
                <td className="left">
                  <select aria-label={t('users.role')} value={m.role} disabled={m.userId === app.me.userId} onChange={(e) => update.mutate({ userId: m.userId, role: e.target.value as Role, active: m.active })}>
                    {(['ADMIN', 'USER', 'READER'] as Role[]).map((r) => <option key={r} value={r}>{t(`role.${r}`)}</option>)}
                  </select>
                </td>
                <td className="num muted">{m.lastLoginAt ? app.fmt.date(m.lastLoginAt.slice(0, 10), 'short') : t('users.never')}</td>
                <td>{m.userId !== app.me.userId && <button className="btn ghost small" onClick={() => update.mutate({ userId: m.userId, role: m.role, active: !m.active })}>{m.active ? t('users.deactivate') : t('users.activate')}</button>}</td>
              </tr>
            ))}
          </tbody>
        </table>
      </section>
      <section className="card flush">
        <div className="card-head"><h2>{t('users.holders')}</h2><button className="btn small" onClick={() => setHolder({ name: '', userId: null })}>+ {t('users.newHolder')}</button></div>
        <p className="small muted" style={{ margin: '0 20px 8px' }}>{t('users.holdersHint')}</p>
        <table className="data">
          <thead><tr><th>{t('app.name')}</th><th className="left">{t('users.linkedUser')}</th><th /></tr></thead>
          <tbody>
            {(holders.data ?? []).map((h) => (
              <tr key={h.holderId}>
                <td className="name">{h.name}</td>
                <td className="left">{members.data?.find((m) => m.userId === h.userId)?.name ?? '—'}</td>
                <td style={{ whiteSpace: 'nowrap' }}><button className="btn ghost small" onClick={() => setHolder(h)}>{t('app.edit')}</button>
                  <button className="btn ghost small danger" onClick={() => delHolder.mutate(h.holderId)}>{t('app.delete')}</button></td>
              </tr>
            ))}
          </tbody>
        </table>
      </section>
      <Modal title={t('users.invite')} open={invite != null} onClose={() => setInvite(null)}>
        {invite && (
          <form className="form" onSubmit={(e) => { e.preventDefault(); add.mutate(undefined) }}>
            <ErrorBox error={add.error} />
            <Field label={t('users.email')}><input type="email" required value={invite.email} onChange={(e) => setInvite({ ...invite, email: e.target.value })} /></Field>
            <Field label={t('app.name')}><input value={invite.name} onChange={(e) => setInvite({ ...invite, name: e.target.value })} /></Field>
            <Field label={t('users.role')}><select value={invite.role} onChange={(e) => setInvite({ ...invite, role: e.target.value as Role })}>{(['ADMIN', 'USER', 'READER'] as Role[]).map((r) => <option key={r} value={r}>{t(`role.${r}`)}</option>)}</select></Field>
            <div className="form-actions"><button type="button" className="btn" onClick={() => setInvite(null)}>{t('app.cancel')}</button><button className="btn primary">{t('app.save')}</button></div>
          </form>
        )}
      </Modal>
      <Modal title={holder?.holderId ? t('users.editHolder') : t('users.newHolder')} open={holder != null} onClose={() => setHolder(null)}>
        {holder && (
          <form className="form" onSubmit={(e) => { e.preventDefault(); saveHolder.mutate(undefined) }}>
            <ErrorBox error={saveHolder.error} />
            <Field label={t('app.name')}><input required value={holder.name} onChange={(e) => setHolder({ ...holder, name: e.target.value })} /></Field>
            <Field label={t('users.linkedUser')}>
              <select value={holder.userId ?? ''} onChange={(e) => setHolder({ ...holder, userId: e.target.value ? Number(e.target.value) : null })}>
                <option value="">—</option>{(members.data ?? []).map((m) => <option key={m.userId} value={m.userId}>{m.name}</option>)}
              </select>
            </Field>
            <div className="form-actions"><button type="button" className="btn" onClick={() => setHolder(null)}>{t('app.cancel')}</button><button className="btn primary">{t('app.save')}</button></div>
          </form>
        )}
      </Modal>
    </>
  )
}
