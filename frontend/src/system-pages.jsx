import { useState } from 'react'
import { Link } from 'react-router'
import { api } from './api.js'
import { localDate } from './format.js'
import { PageNav, Resource, useResource } from './public-pages.jsx'
import { query } from './report-query.js'

const base = '/api/v1/system'
const userStatuses = { ACTIVE: 'Активен', BLOCKED: 'Заблокирован', DISABLED: 'Отключён' }
const organizationStatuses = { ACTIVE: 'Работает', DISABLED: 'Отключена' }

function SystemLinks() {
  return <nav className="action-row" aria-label="Системное управление">
    <Link className="button secondary" to="/system/users">Пользователи</Link>
    <Link className="button secondary" to="/system/organizations">Организации</Link>
    <Link className="button secondary" to="/system/audit">Журнал</Link>
    <Link className="button secondary" to="/system/metrics">Метрики</Link>
  </nav>
}

function StatusEditor({ item, endpoint, statuses, onSaved, own = false }) {
  const [status, setStatus] = useState(item.status)
  const [busy, setBusy] = useState(false)
  const [message, setMessage] = useState('')
  async function save() {
    if (!window.confirm(`Изменить статус на «${statuses[status]}»?`)) return
    setBusy(true); setMessage('')
    try { await api(`${endpoint}/${item.id}/status`, { method: 'PUT', body: { status } }); setMessage('Статус обновлён.'); onSaved() }
    catch (error) { setMessage(error.message) }
    finally { setBusy(false) }
  }
  return <div className="inline-form"><label className="field">Статус<select value={status} disabled={own} onChange={event => setStatus(event.target.value)}>
    {Object.entries(statuses).map(([value, label]) => <option key={value} value={value}>{label}</option>)}</select></label>
    <button className="button secondary" type="button" disabled={own || busy || status === item.status} onClick={save}>Сохранить статус</button>
    {own && <small className="hint">Свой статус изменить нельзя.</small>}
    {message && <p role="status" className={message === 'Статус обновлён.' ? 'success-note' : 'form-error'}>{message}</p>}
  </div>
}

function SearchFilters({ status, setStatus, q, setQ, statuses, apply }) {
  return <form className="report-filters" onSubmit={event => { event.preventDefault(); apply() }}>
    <label className="field">Поиск<input type="search" value={q} maxLength={100} onChange={event => setQ(event.target.value)} placeholder="Название или e-mail" /></label>
    <label className="field">Статус<select value={status} onChange={event => setStatus(event.target.value)}>
      <option value="">Все статусы</option>{Object.entries(statuses).map(([value, label]) => <option key={value} value={value}>{label}</option>)}</select></label>
    <button className="button primary">Найти</button></form>
}

export function SystemUsers({ account }) {
  const [q, setQ] = useState('')
  const [status, setStatus] = useState('')
  const [applied, setApplied] = useState({ q: '', status: '' })
  const [page, setPage] = useState(0)
  const users = useResource(`${base}/users?${query({ ...applied, page, size: 20 })}`)
  return <div className="page-shell"><h1>Пользователи</h1><SystemLinks />
    <SearchFilters q={q} setQ={setQ} status={status} setStatus={setStatus} statuses={userStatuses}
      apply={() => { setPage(0); setApplied({ q: q.trim(), status }) }} />
    <Resource result={users}>{data => <>{data.items.length ? <div className="admin-stack">{data.items.map(item =>
      <article className="admin-item" key={item.id}><strong>{item.displayName} · {item.email}</strong>
        <span>{userStatuses[item.status]} · {item.emailVerified ? 'Почта подтверждена' : 'Почта не подтверждена'} · создан {localDate(item.createdAt, 'UTC')} UTC</span>
        <small>ID: {item.id}</small><StatusEditor item={item} endpoint={`${base}/users`} statuses={userStatuses} onSaved={users.retry} own={item.id === account.id} />
      </article>)}</div> : <p className="feedback">Пользователей не найдено.</p>}
      <PageNav page={page} total={data.total} onChange={setPage} /></>}</Resource>
  </div>
}

export function SystemOrganizations() {
  const [q, setQ] = useState('')
  const [status, setStatus] = useState('')
  const [applied, setApplied] = useState({ q: '', status: '' })
  const [page, setPage] = useState(0)
  const organizations = useResource(`${base}/organizations?${query({ ...applied, page, size: 20 })}`)
  return <div className="page-shell"><h1>Организации</h1><SystemLinks />
    <SearchFilters q={q} setQ={setQ} status={status} setStatus={setStatus} statuses={organizationStatuses}
      apply={() => { setPage(0); setApplied({ q: q.trim(), status }) }} />
    <Resource result={organizations}>{data => <>{data.items.length ? <div className="admin-stack">{data.items.map(item =>
      <article className="admin-item" key={item.id}><strong>{item.name}</strong>
        <span>{organizationStatuses[item.status]} · создана {localDate(item.createdAt, 'UTC')} UTC</span>
        <small>ID: {item.id}</small><StatusEditor item={item} endpoint={`${base}/organizations`} statuses={organizationStatuses} onSaved={organizations.retry} />
        <Link to={`/system/audit?organizationId=${item.id}`}>Записи журнала ↗</Link>
      </article>)}</div> : <p className="feedback">Организаций не найдено.</p>}
      <PageNav page={page} total={data.total} onChange={setPage} /></>}</Resource>
  </div>
}

export function SystemMetrics() {
  const metrics = useResource(`${base}/metrics`, 15000)
  return <div className="page-shell"><h1>Метрики</h1><SystemLinks />
    <p className="lead">Текущий срез с сервера. Обновляется каждые 15 секунд.</p>
    <Resource result={metrics}>{data => <><div className="metric-grid">
      <div className="metric primary"><span>Ожидающие талоны</span><strong>{data.waitingTickets}</strong></div>
      <div className="metric"><span>Готово в outbox</span><strong>{data.readyOutbox}</strong></div>
      <div className="metric"><span>Возраст старейшей задачи</span><strong className="metric-text">{data.oldestReadyOutboxSeconds} с</strong></div>
      <div className="metric"><span>Ожидающие уведомления</span><strong>{data.pendingNotifications}</strong></div>
      <div className="metric"><span>Неудачные уведомления</span><strong>{data.failedNotifications}</strong></div>
      <div className="metric"><span>Неудачные попытки за час</span><strong>{data.failedDeliveryAttemptsLastHour}</strong></div>
    </div><button className="button secondary" onClick={metrics.retry}>Обновить</button></>}</Resource>
  </div>
}

export { SystemLinks }
