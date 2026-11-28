import { useState } from 'react'
import { Link, useParams } from 'react-router'
import { api } from './api.js'
import { useAllPages } from './admin-pages.jsx'
import { PageNav, Resource, useResource } from './public-pages.jsx'

const statuses = { OPEN: 'Открыто', PAUSED: 'Пауза', CLOSED: 'Закрыто' }
const ticketStatuses = { CALLED: 'Вызван', IN_SERVICE: 'Обслуживается' }

export function OperatorHome() {
  const [page, setPage] = useState(0)
  const windows = useResource(`/api/v1/operator/windows?page=${page}&size=20`, 15000)
  return <div className="page-shell"><h1>Мои окна</h1>
    <Resource result={windows}>{data => data.items.length ? <><div className="card-grid">{data.items.map(item =>
      <Link className="card card-link" key={item.id} to={`/operator/windows/${item.id}`}>
        <h2>Окно {item.number}</h2><p>{item.organizationName} · {item.branchName}</p>
        <span className="muted">{statuses[item.status] || item.status}</span>
        <span className="card-action">{item.currentTicketNumber ? `Талон ${item.currentTicketNumber}` : 'Открыть рабочее место'} ↗</span>
      </Link>)}</div><PageNav page={page} total={data.total} onChange={setPage} /></>
      : <p className="feedback">Назначенных окон нет. Попросите администратора назначить вас на окно филиала.</p>}</Resource>
  </div>
}

export function OperatorWindow() {
  const { windowId } = useParams()
  const windows = useAllPages('/api/v1/operator/windows', 15000)
  const [serviceId, setServiceId] = useState('')
  const [status, setStatus] = useState('')
  const [reason, setReason] = useState('')
  const [skipReason, setSkipReason] = useState('')
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const [notice, setNotice] = useState('')
  const item = windows.items.find(window => window.id === windowId)
  const services = useAllPages(item ? `/api/v1/organizations/${item.organizationId}/branches/${item.branchId}/services` : null)
  async function command(path, method = 'POST', body) {
    setBusy(true); setError(''); setNotice('')
    try {
      const result = await api(path, { method, body })
      setNotice(path.includes('/call') && result == null ? 'В очереди нет ожидающих талонов.' : 'Состояние обновлено.')
      windows.retry()
    } catch (failure) { setError(failure.message); windows.retry() }
    finally { setBusy(false) }
  }
  if (windows.loading) return <div className="page-shell"><p role="status">Загружаем окно…</p></div>
  if (windows.error) return <div className="page-shell"><p className="form-error" role="alert">{windows.error.message}</p></div>
  if (!item) return <div className="page-shell"><h1>Окно не найдено</h1><p>Назначение могло быть отозвано.</p><Link to="/operator">Мои окна</Link></div>
  const currentStatus = status || item.status
  const allowedServices = services.items.filter(service => item.serviceIds.includes(service.id))
  const ticket = item.currentTicketId
  return <div className="page-shell"><Link className="back-link" to="/operator">← Мои окна</Link>
    <div className="page-heading"><h1>Окно {item.number}</h1><span className="page-meta">{item.organizationName} · {item.branchName}</span></div>
    <p className="lead">{item.name || 'Рабочее место оператора'} · {item.branchTimezone}</p>
    <div className="metric-grid"><div className="metric primary"><span>Состояние окна</span><strong className="metric-text">{statuses[item.status] || item.status}</strong></div>
      <div className="metric"><span>Текущий талон</span><strong className="metric-text">{item.currentTicketNumber || 'Нет данных'}</strong></div>
      <div className="metric"><span>Статус талона</span><strong className="metric-text">{ticketStatuses[item.currentTicketStatus] || item.currentTicketStatus || 'Нет данных'}</strong></div>
      <div className="metric"><span>Услуг назначено</span><strong>{item.serviceIds.length}</strong></div></div>
    <section className="admin-section"><h2>Состояние окна</h2><div className="inline-form">
      <label className="field">Новый статус<select value={currentStatus} onChange={event => setStatus(event.target.value)}>
        {Object.entries(statuses).map(([code, label]) => <option key={code} value={code}>{label}</option>)}</select></label>
      <label className="field">Причина<input maxLength={500} value={reason} onChange={event => setReason(event.target.value)} /></label>
      <button className="button secondary" disabled={busy || currentStatus === item.status} onClick={() => command(`/api/v1/operator/windows/${windowId}/status`, 'PUT', { status: currentStatus, reason })}>Применить</button>
    </div></section>
    <section className="admin-section"><h2>Очередь</h2>
      <p>Выберите назначенную услугу или вызовите следующего клиента из всех доступных услуг окна.</p>
      <div className="inline-form"><label className="field">Услуга<select value={serviceId} onChange={event => setServiceId(event.target.value)}>
        <option value="">Все назначенные услуги</option>{allowedServices.map(service => <option key={service.id} value={service.id}>{service.code} · {service.name}</option>)}</select></label>
        <button className="button primary" disabled={busy || item.status !== 'OPEN' || Boolean(ticket) || !item.serviceIds.length}
          onClick={() => command(`/api/v1/operator/windows/${windowId}/call${serviceId ? `?serviceId=${encodeURIComponent(serviceId)}` : ''}`)}>Вызвать следующего</button></div>
      {item.status !== 'OPEN' && <p className="hint">Для вызова откройте окно.</p>}
      {ticket && <div className="callout operator-ticket"><div><strong>Талон {item.currentTicketNumber}</strong><p>{ticketStatuses[item.currentTicketStatus] || item.currentTicketStatus}</p></div>
        {item.currentTicketStatus === 'CALLED' ? <div className="action-row">
          <button className="button light" disabled={busy} onClick={() => command(`/api/v1/operator/windows/${windowId}/tickets/${ticket}/start`)}>Начать обслуживание</button>
          <button className="button secondary" disabled={busy} onClick={() => command(`/api/v1/operator/windows/${windowId}/tickets/${ticket}/skip`, 'POST', { reason: skipReason || null })}>Неявка</button>
        </div> : item.currentTicketStatus === 'IN_SERVICE' && <button className="button light" disabled={busy} onClick={() => command(`/api/v1/operator/windows/${windowId}/tickets/${ticket}/complete`)}>Завершить обслуживание</button>}</div>}
      {ticket && item.currentTicketStatus === 'CALLED' && <label className="field operator-reason">Причина неявки (необязательно)<input maxLength={500} value={skipReason} onChange={event => setSkipReason(event.target.value)} /></label>}
      {error && <p className="form-error" role="alert">{error}</p>}
      {notice && <p className="success-note" role="status">{notice}</p>}
      <div className="action-row"><button className="button secondary" onClick={windows.retry}>Обновить</button>
        <Link className="button secondary" to={`/organizations/${item.organizationId}/branches/${item.branchId}/board`}>Табло филиала</Link></div>
      <p className="hint">Состояние окна и талона обновляется каждые 15 секунд.</p>
    </section>
  </div>
}
