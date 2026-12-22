import { useState } from 'react'
import { useTranslation } from 'react-i18next'
import { useQuery } from '@tanstack/react-query'
import { authPost } from '../api/client'
import { Mark, Wordmark } from '../components/Brand'
import { Field } from '../components/Ui'
import { Button } from '../components/Button'
import { Icon } from '../components/Icons'

interface Providers { providers: { id: string; name: string; url: string }[]; devLogin: boolean }

export default function Login({ onLogin }: { onLogin: () => void }) {
  const { t } = useTranslation()
  const error = new URLSearchParams(window.location.search).get('error')
  const q = useQuery({ queryKey: ['providers'], queryFn: () => fetch('/api/v1/auth/providers').then((r) => r.json() as Promise<Providers>) })
  const [email, setEmail] = useState('')
  const [busy, setBusy] = useState(false)
  return (
    <div className="login">
      <div className="card">
        <div style={{ display: 'flex', alignItems: 'center', gap: 10 }}><Mark size={36} /><Wordmark /></div>
        <div>
          <h1>{t('login.title')}</h1>
          <p className="muted" style={{ margin: '4px 0 0' }}>{t('login.subtitle')}</p>
        </div>
        {error && <div className="alert warn" role="alert">{t(`login.error_${error}`, { defaultValue: t('login.error_oauth_failed') })}</div>}
        {q.data?.providers.map((p) => (
          <a key={p.id} className="btn provider" href={p.url}><Icon.login />{t('login.with', { name: p.name })}</a>
        ))}
        {q.data && q.data.providers.length === 0 && !q.data.devLogin && <p className="muted">{t('login.noProvider')}</p>}
        {q.data?.devLogin && (
          <form className="form" onSubmit={async (e) => {
            e.preventDefault()
            setBusy(true)
            const r = await authPost('/api/v1/auth/dev-login', { email })
            setBusy(false)
            if (r.ok) onLogin()
          }}>
            <p className="small muted" style={{ margin: 0 }}>{t('login.devTitle')}</p>
            <Field label={t('login.devEmail')}><input type="email" required value={email} onChange={(e) => setEmail(e.target.value)} /></Field>
            <Button icon="login" primary disabled={busy}>{t('login.devSubmit')}</Button>
          </form>
        )}
      </div>
    </div>
  )
}
