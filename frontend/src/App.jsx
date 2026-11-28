import { useEffect, useState } from 'react'
import { Link, NavLink, Route, Routes, useLocation, useNavigate } from 'react-router'
import { api } from './api.js'
import { Home, Organization, Branch, ServiceQueue, Board } from './public-pages.jsx'
import { Login, Register, ForgotPassword, ResetPassword, ConfirmEmail } from './auth-pages.jsx'
import { ClientAnalytics, Notifications, Profile, TicketCard, Tickets } from './client-pages.jsx'
import { BranchAdmin, OrganizationAdmin, Organizations, OrganizationStaff } from './admin-pages.jsx'
import { OperatorHome, OperatorWindow } from './operator-pages.jsx'
import { AuditPage, OrganizationAnalytics } from './report-pages.jsx'
import { SystemMetrics, SystemOrganizations, SystemUsers } from './system-pages.jsx'

function Header({ account, logout, busy }) {
  return <header className="site-header"><div className="header-inner">
    <Link className="brand" to="/" aria-label="QueueForge: на главную"><span className="brand-symbol">Q</span><span>QueueForge</span></Link>
    <nav className="main-nav" aria-label="Основная навигация"><NavLink to="/" end>Каталог</NavLink>
      {account && <><NavLink to="/app/tickets">Мои талоны</NavLink><NavLink to="/app/analytics">Аналитика</NavLink>
        <NavLink to="/app/notifications">Уведомления</NavLink><NavLink to="/app/profile">Профиль</NavLink>
        <NavLink to="/admin/organizations">Организации</NavLink>
        {account.roles?.includes('OPERATOR') && <NavLink to="/operator">Оператор</NavLink>}
        {account.roles?.includes('SYSTEM_ADMIN') && <NavLink to="/system/users">Система</NavLink>}
        </>}
    </nav>
    <div className="header-account">{account ? <>
      <span className="account-name" title={account.email}>{account.displayName}</span>
      {!account.emailVerified && <Link className="header-verify" to="/email/confirm">Подтвердить почту</Link>}
      <button className="text-button header-action" onClick={logout} disabled={busy}>Выйти</button>
    </> : <><Link className="header-action" to="/login">Войти</Link><Link className="button header-register" to="/register">Регистрация</Link></>}</div>
  </div></header>
}

function ClientRoute({ account, ready, children }) {
  const location = useLocation()
  if (!ready) return <p className="feedback" role="status">Проверяем сеанс…</p>
  return account ? children : <div className="page-shell"><h1>Войдите в аккаунт</h1>
    <Link className="button primary" to="/login" state={{ from: location.pathname }}>Войти</Link></div>
}

function SystemRoute({ account, ready, children }) {
  if (!ready) return <p className="feedback" role="status">Проверяем сеанс…</p>
  if (!account) return <ClientRoute account={account} ready={ready}>{children}</ClientRoute>
  return account.roles?.includes('SYSTEM_ADMIN') ? children : <div className="page-shell"><h1>Доступ запрещён</h1>
    <p>Для этого раздела нужна роль системного администратора.</p></div>
}

export default function App() {
  const [account, setAccount] = useState(null)
  const [ready, setReady] = useState(false)
  const [busy, setBusy] = useState(false)
  const [authError, setAuthError] = useState('')
  const navigate = useNavigate()
  const { pathname } = useLocation()

  useEffect(() => { window.scrollTo({ top: 0, left: 0, behavior: 'instant' }) }, [pathname])

  async function refreshAccount() {
    try { setAccount(await api('/api/v1/auth/me')); setAuthError('') }
    catch (error) {
      if (error.status !== 401) setAuthError(error.message)
      setAccount(null)
    } finally { setReady(true) }
  }

  useEffect(() => { refreshAccount() }, [])

  async function logout() {
    setBusy(true)
    try { await api('/api/v1/auth/logout', { method: 'POST' }); setAccount(null); navigate('/') }
    catch (error) { setAuthError(error.message) }
    finally { setBusy(false) }
  }

  return <><a className="skip-link" href="#main">К содержимому</a>
    <Header account={account} logout={logout} busy={busy} />
    <main id="main">{authError && <div className="global-error" role="alert">{authError}</div>}
      <Routes>
        <Route path="/" element={<Home />} />
        <Route path="/organizations/:organizationId" element={<Organization />} />
        <Route path="/organizations/:organizationId/branches/:branchId" element={<Branch />} />
        <Route path="/organizations/:organizationId/branches/:branchId/services/:serviceId" element={<ServiceQueue account={account} />} />
        <Route path="/organizations/:organizationId/branches/:branchId/board" element={<Board />} />
        <Route path="/login" element={<Login onLogin={account => { setAccount(account); setAuthError('') }} />} />
        <Route path="/register" element={<Register />} />
        <Route path="/password/forgot" element={<ForgotPassword />} />
        <Route path="/password/reset" element={<ResetPassword />} />
        <Route path="/email/confirm" element={<ConfirmEmail account={account} refreshAccount={refreshAccount} />} />
        <Route path="/app/tickets" element={<ClientRoute account={account} ready={ready}><Tickets /></ClientRoute>} />
        <Route path="/app/tickets/:ticketId" element={<ClientRoute account={account} ready={ready}><TicketCard /></ClientRoute>} />
        <Route path="/app/analytics" element={<ClientRoute account={account} ready={ready}><ClientAnalytics /></ClientRoute>} />
        <Route path="/app/profile" element={<ClientRoute account={account} ready={ready}><Profile refreshAccount={refreshAccount} /></ClientRoute>} />
        <Route path="/app/notifications" element={<ClientRoute account={account} ready={ready}><Notifications /></ClientRoute>} />
        <Route path="/admin/organizations" element={<ClientRoute account={account} ready={ready}><Organizations account={account} refreshAccount={refreshAccount} /></ClientRoute>} />
        <Route path="/admin/organizations/:organizationId" element={<ClientRoute account={account} ready={ready}><OrganizationAdmin /></ClientRoute>} />
        <Route path="/admin/organizations/:organizationId/branches/:branchId" element={<ClientRoute account={account} ready={ready}><BranchAdmin /></ClientRoute>} />
        <Route path="/admin/organizations/:organizationId/staff" element={<ClientRoute account={account} ready={ready}><OrganizationStaff account={account} /></ClientRoute>} />
        <Route path="/admin/organizations/:organizationId/analytics" element={<ClientRoute account={account} ready={ready}><OrganizationAnalytics /></ClientRoute>} />
        <Route path="/admin/organizations/:organizationId/audit" element={<ClientRoute account={account} ready={ready}><AuditPage /></ClientRoute>} />
        <Route path="/operator" element={<ClientRoute account={account} ready={ready}><OperatorHome /></ClientRoute>} />
        <Route path="/operator/windows/:windowId" element={<ClientRoute account={account} ready={ready}><OperatorWindow /></ClientRoute>} />
        <Route path="/system/users" element={<SystemRoute account={account} ready={ready}><SystemUsers account={account} /></SystemRoute>} />
        <Route path="/system/organizations" element={<SystemRoute account={account} ready={ready}><SystemOrganizations /></SystemRoute>} />
        <Route path="/system/audit" element={<SystemRoute account={account} ready={ready}><AuditPage system /></SystemRoute>} />
        <Route path="/system/metrics" element={<SystemRoute account={account} ready={ready}><SystemMetrics /></SystemRoute>} />
        <Route path="*" element={<div className="page-shell"><h1>Страница не найдена</h1><Link to="/">Вернуться в каталог</Link></div>} />
      </Routes>
    </main>
    <footer className="site-footer"><span>QueueForge</span><span>Электронная очередь</span><Link to="/">Каталог организаций</Link></footer>
    {!ready && <span className="sr-only" role="status">Проверяем сеанс…</span>}
  </>
}
