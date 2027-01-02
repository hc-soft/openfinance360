import { useEffect, useState, type ReactNode } from 'react'
import { NavLink, Outlet, useNavigate } from 'react-router'
import { useTranslation } from 'react-i18next'
import { api, logout } from '../api/client'
import { useGet } from '../api/hooks'
import { PERIODS, type PeriodCode } from '../api/types'
import { useApp } from '../lib/app'
import { LANGUAGES } from '../i18n'
import { Logo } from './Brand'
import { Icon } from './Icons'
import { Button } from './Button'

function NavItem({ to, icon, children, end }: { to: string; icon: ReactNode; children: ReactNode; end?: boolean }) {
  return (
    <NavLink to={to} end={end} className={({ isActive }) => `nav-link${isActive ? ' active' : ''}`}>
      {icon}<span className="label">{children}</span>
    </NavLink>
  )
}

export function Layout() {
  const app = useApp()
  const { t, i18n } = useTranslation()
  const nav = useNavigate()
  const [collapsed, setCollapsed] = useState(localStorage.getItem('of360.collapsed') === '1')
  const [menu, setMenu] = useState(false)
  const initials = app.me.name.split(/\s+/).map((s) => s[0]).join('').slice(0, 2).toUpperCase()
  const role = app.permissions?.role

  const saveProfile = async (patch: { locale?: string | null; theme?: string }) => {
    await api('PUT', '/me', { name: app.me.name, locale: app.me.locale, theme: app.me.theme, ...patch })
    if (patch.locale !== undefined) {
      if (patch.locale) i18n.changeLanguage(patch.locale)
      else { localStorage.removeItem('of360.lang'); i18n.changeLanguage(navigator.language.split('-')[0]) }
    }
    app.refreshMe()
  }

  return (
    <div className="shell">
      <nav className={`sidebar${collapsed ? ' collapsed' : ''}`} aria-label={t('nav.mainNav')}>
        <div className="brand-block">
          <Logo />
          <AppVersion />
        </div>
        {app.me.workspaces.length > 0 && (
          <div className="ws-switch">
            <label htmlFor="ws" className="label">{t('nav.workspace')}</label>
            <select id="ws" value={app.workspaceId ?? ''} onChange={(e) => { app.selectWorkspace(Number(e.target.value)); nav('/') }}>
              {app.me.workspaces.map((w) => <option key={w.workspaceId} value={w.workspaceId}>{w.workspaceName}</option>)}
            </select>
          </div>
        )}
        {app.workspaceId != null && (
          <>
            <NavItem to="/" end icon={<Icon.dashboard />}>{t('nav.dashboard')}</NavItem>
            <NavItem to="/detailed" icon={<Icon.detail />}>{t('nav.detailed')}</NavItem>
            <NavItem to="/reports" icon={<Icon.report />}>{t('nav.reports')}</NavItem>
            <NavItem to="/projections" icon={<Icon.projection />}>{t('nav.projections')}</NavItem>
            <NavItem to="/real-estate" icon={<Icon.home />}>{t('nav.realEstate')}</NavItem>
            <div className="nav-sep" />
            <NavItem to="/accounts" icon={<Icon.accounts />}>{t('nav.accounts')}</NavItem>
            <NavItem to="/assets" icon={<Icon.assets />}>{t('nav.assets')}</NavItem>
            <div className="nav-sep" />
            <NavItem to="/lists" icon={<Icon.lists />}>{t('nav.lists')}</NavItem>
            {role === 'ADMIN' && <NavItem to="/users" icon={<Icon.users />}>{t('nav.users')}</NavItem>}
            {role === 'ADMIN' && <NavItem to="/bank-connections" icon={<Icon.bank />}>{t('nav.bankConnections')}</NavItem>}
            {role === 'ADMIN' && <NavItem to="/parameters" icon={<Icon.settings />}>{t('nav.parameters')}</NavItem>}
          </>
        )}
        {app.me.serverAdmin && <NavItem to="/server" icon={<Icon.server />}>{t('nav.server')}</NavItem>}
        <div className="spacer" />
        <button className="nav-link" style={{ border: 0, background: 'none' }} onClick={() => { localStorage.setItem('of360.collapsed', collapsed ? '0' : '1'); setCollapsed(!collapsed) }}
          aria-label={collapsed ? t('nav.expand') : t('nav.collapse')}>
          <Icon.menu /><span className="label">{collapsed ? t('nav.expand') : t('nav.collapse')}</span>
        </button>
        <div className="user-box">
          <button className="user-head" aria-expanded={menu} onClick={() => setMenu(!menu)}>
            <span className="avatar">{initials}</span>
            <span className="label" style={{ display: 'flex', flexDirection: 'column' }}>
              <span style={{ fontWeight: 500 }}>{app.me.name}</span>
              <span className="small muted">{role ? t(`role.${role}`) : app.me.email}</span>
            </span>
          </button>
          {menu && (
            <div className="user-menu">
              <label className="field">{t('nav.language')}
                <select value={app.me.locale ?? ''} onChange={(e) => saveProfile({ locale: e.target.value || null })}>
                  <option value="">{t('profile.browser')}</option>
                  {LANGUAGES.filter((l) => app.me.languages.includes(l)).map((l) => <option key={l} value={l}>{t(`lang.${l}`)}</option>)}
                </select>
              </label>
              <label className="field">{t('nav.theme')}
                <select value={app.me.theme} onChange={(e) => saveProfile({ theme: e.target.value })}>
                  <option value="system">{t('nav.themeSystem')}</option>
                  <option value="light">{t('nav.themeLight')}</option>
                  <option value="dark">{t('nav.themeDark')}</option>
                </select>
              </label>
              <Button icon="logout" onClick={async () => { await logout(); window.location.href = '/login' }}>{t('nav.logout')}</Button>
            </div>
          )}
        </div>
      </nav>
      <main className="content">
        <Outlet />
      </main>
    </div>
  )
}

interface VersionInfo { version: string; commit?: string; buildTime?: string }

/** Version under the logo; the tooltip details the interface and server builds. */
export function AppVersion() {
  const { t, i18n } = useTranslation()
  const server = useGet<VersionInfo>('/version').data
  const when = (iso?: string | null) => (iso ? new Intl.DateTimeFormat(i18n.language, { dateStyle: 'medium', timeStyle: 'short' }).format(new Date(iso)) : '')
  const line = (label: string, v: string, iso?: string | null, commit?: string | null) =>
    `${label} ${v}${iso ? ` (${t('nav.versionBuilt', { date: when(iso) })})` : ''}${commit ? ` · ${commit}` : ''}`
  const details = [line(t('nav.versionUi'), __APP_VERSION__, __APP_BUILD_TIME__, __APP_COMMIT__)]
  if (server) details.push(line(t('nav.versionServer'), server.version, server.buildTime, server.commit))
  // Interface and server are built separately, so their build times differ: compare the commits when both are known.
  const differs = server != null && (server.commit && __APP_COMMIT__ ? server.commit !== __APP_COMMIT__ : server.version.split('+')[0] !== __APP_VERSION__.split('+')[0])
  return (
    <div className="app-version label" title={details.join('\n')}>
      {t('nav.version', { version: __APP_VERSION__ })}
      {differs && <><br />{t('nav.versionServer')} {server.version}</>}
    </div>
  )
}

const DATE_STYLE = { minHeight: 36, border: '1px solid var(--line)', borderRadius: 8, padding: '0 8px', background: 'var(--surface)' }

/** End date of the dashboards, today unless one is picked; kept until the user returns to today. */
function EndDate() {
  const app = useApp()
  const { t } = useTranslation()
  // What is being typed: a year typed digit by digit must not reach the server before it is complete.
  const [draft, setDraft] = useState(app.endDate)
  useEffect(() => setDraft(app.endDate), [app.endDate])
  // The browser's own day: toISOString() would give yesterday just after midnight.
  const now = new Date().toLocaleDateString('en-CA')
  const pick = (v: string) => {
    setDraft(v)
    if (v === '') app.setEndDate('')
    else if (v >= '1900-01-01') app.setEndDate(v < now ? v : '')
  }
  return (
    <>
      <label className="end-date small muted">
        {t('period.endDate')}
        <input type="date" value={draft || now} max={now} onChange={(e) => pick(e.target.value)} onBlur={() => setDraft(app.endDate)} style={DATE_STYLE} />
      </label>
      {app.endDate && <Button icon="refresh" small type="button" onClick={() => pick('')}>{t('period.today')}</Button>}
    </>
  )
}

/** Global period selector and privacy toggle (top bar of dashboards and lists). */
export function PeriodBar({ children, withEndDate }: { children?: ReactNode; withEndDate?: boolean }) {
  const app = useApp()
  const { t } = useTranslation()
  return (
    <div className="toolbar">
      <div role="group" aria-label={t('period.label')} className="segmented">
        {PERIODS.map((p) => (
          <button key={p} aria-pressed={app.period === p} onClick={() => app.setPeriod(p as PeriodCode)}>{t(`period.${p}`)}</button>
        ))}
        <button aria-pressed={app.period === 'custom'} onClick={() => app.setPeriod('custom')}>{t('period.custom')}</button>
      </div>
      {app.period === 'custom' && (
        <input type="date" aria-label={t('period.custom')} value={app.customFrom} onChange={(e) => app.setCustomFrom(e.target.value)}
          style={DATE_STYLE} />
      )}
      {withEndDate && <EndDate />}
      {children}
      <PrivacyToggle />
    </div>
  )
}

export function PrivacyToggle() {
  const app = useApp()
  const { t } = useTranslation()
  return (
    <button className="icon-btn" aria-pressed={app.hidden} aria-label={app.hidden ? t('nav.showAmounts') : t('nav.hideAmounts')} title={app.hidden ? t('nav.showAmounts') : t('nav.hideAmounts')}
      onClick={() => app.setHidden(!app.hidden)}>
      {app.hidden ? <Icon.eyeOff /> : <Icon.eye />}
    </button>
  )
}

/** [toEndDate]: on a dashboard, whose period stops at the chosen end date. */
export function usePeriodLabel(toEndDate?: boolean) {
  const app = useApp()
  const { t } = useTranslation()
  const label = app.period === 'custom' ? t('period.long.custom', { date: app.fmt.date(app.customFrom) }) : t(`period.long.${app.period}`)
  return toEndDate && app.endDate ? `${label} ${t('period.until', { date: app.fmt.date(app.endDate) })}` : label
}
