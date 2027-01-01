import { lazy, Suspense, useCallback, useEffect, useState } from 'react'
import { BrowserRouter, Navigate, Route, Routes, useLocation } from 'react-router'
import { useTranslation } from 'react-i18next'
import { api, refresh } from './api/client'
import type { Me } from './api/types'
import { Layout } from './components/Layout'
import { Loading } from './components/Ui'
import { AppProvider, useApp } from './lib/app'
import Login from './pages/Login'

const Dashboard = lazy(() => import('./pages/Dashboard'))
const Detailed = lazy(() => import('./pages/Detailed'))
const Reports = lazy(() => import('./pages/Reports'))
const Projections = lazy(() => import('./pages/Projections'))
const CompoundSimulator = lazy(() => import('./pages/CompoundSimulator'))
const Accounts = lazy(() => import('./pages/Accounts'))
const AccountDetail = lazy(() => import('./pages/AccountDetail'))
const PositionDetail = lazy(() => import('./pages/PositionDetail'))
const Assets = lazy(() => import('./pages/Assets'))
const AssetDetail = lazy(() => import('./pages/AssetDetail'))
const RealEstate = lazy(() => import('./pages/RealEstate'))
const Lists = lazy(() => import('./pages/Lists'))
const Users = lazy(() => import('./pages/Users'))
const BankConnections = lazy(() => import('./pages/BankConnections'))
const Parameters = lazy(() => import('./pages/Parameters'))
const Server = lazy(() => import('./pages/Server'))

function NoWorkspace() {
  const { t } = useTranslation()
  return (
    <div className="card">
      <h2>{t('noWorkspace.title')}</h2>
      <p className="muted">{t('noWorkspace.text')}</p>
    </div>
  )
}

function Home() {
  const app = useApp()
  return app.workspaceId == null ? <NoWorkspace /> : <Dashboard />
}

function MovedToLists({ tab }: { tab: string }) {
  return <Navigate to={{ pathname: `/lists/${tab}`, search: useLocation().search }} replace />
}

export default function App() {
  const [state, setState] = useState<'loading' | 'out' | 'in'>('loading')
  const [me, setMe] = useState<Me | null>(null)

  const load = useCallback(async () => {
    if (!(await refresh())) return setState('out')
    try {
      setMe(await api<Me>('GET', '/me'))
      setState('in')
    } catch {
      setState('out')
    }
  }, [])

  useEffect(() => { load() }, [load])

  if (state === 'loading') return <Loading />
  return (
    <BrowserRouter>
      {state === 'out' || !me ? (
        <Routes>
          <Route path="*" element={<Login onLogin={() => { window.history.replaceState(null, '', '/'); load() }} />} />
        </Routes>
      ) : (
        <AppProvider me={me} onMeChange={load}>
          <Suspense fallback={<Loading />}>
            <Routes>
              <Route element={<Layout />}>
                <Route index element={<Home />} />
                <Route path="detailed" element={<Detailed />} />
                <Route path="reports/:type?" element={<Reports />} />
                {/* Custom dashboards are chosen on the dashboard. */}
                <Route path="custom" element={<Navigate to="/" replace />} />
                <Route path="projections" element={<Projections />} />
                <Route path="projections/compound" element={<CompoundSimulator />} />
                <Route path="real-estate" element={<RealEstate />} />
                <Route path="accounts" element={<Accounts />} />
                <Route path="accounts/:id" element={<AccountDetail />} />
                <Route path="positions/:id" element={<PositionDetail />} />
                <Route path="assets" element={<Assets />} />
                <Route path="assets/:id" element={<AssetDetail />} />
                {/* Operations are managed from each account page. */}
                <Route path="operations" element={<Navigate to="/accounts" replace />} />
                <Route path="lists/:tab?" element={<Lists />} />
                {/* Asset types and operation categories used to have their own pages. */}
                <Route path="asset-types" element={<MovedToLists tab="asset-types" />} />
                <Route path="categories" element={<MovedToLists tab="categories" />} />
                <Route path="users" element={<Users />} />
                <Route path="bank-connections" element={<BankConnections />} />
                <Route path="parameters" element={<Parameters />} />
                <Route path="server" element={<Server />} />
                <Route path="login" element={<Navigate to="/" replace />} />
                <Route path="*" element={<Navigate to="/" replace />} />
              </Route>
            </Routes>
          </Suspense>
        </AppProvider>
      )}
    </BrowserRouter>
  )
}
