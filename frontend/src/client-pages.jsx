import { useState } from 'react'
import { Link, useLocation, useNavigate, useParams } from 'react-router'
import { api } from './api.js'
import { estimateText, localDate } from './format.js'
import { PageNav, Resource, useResource } from './public-pages.jsx'
import { clearIssueKey, issueKey } from './ticket-intent.js'

const statusNames = {
  WAITING: 'Ожидает вызова', CALLED: 'Вызван', IN_SERVICE: 'Обслуживается',
  COMPLETED: 'Завершён', SKIPPED: 'Неявка', CANCELLED: 'Отменён', EXPIRED: 'Истёк',
}
const events = {
  TICKET_ISSUED: 'Талон выдан', TICKET_CALLED: 'Вызов к окну',
  QUEUE_ADVANCED: 'Очередь приблизилась', TICKET_CANCELLED: 'Талон отменён',
}

export function IssueTicket({ account, branchId, serviceId, queue }) {
  const navigate = useNavigate()
  const location = useLocation()
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState(null)
  const [pending, setPending] = useState(false)
  async function issue() {
    setBusy(true)
    setError(null)
    const key = issueKey(sessionStorage, account.id, branchId, serviceId)
    setPending(true)
    try {
      const ticket = await api('/api/v1/tickets', {
        method: 'POST', body: { branchId, serviceId }, headers: { 'Idempotency-Key': key },
      })
      clearIssueKey(sessionStorage, account.id, branchId, serviceId)
      navigate(`/app/tickets/${ticket.id}`)
    } catch (failure) { setError(failure) } finally { setBusy(false) }
  }
  return <section className="issue-panel" aria-labelledby="issue-title">
    <h2 id="issue-title">Получить талон</h2>
    <p>Сейчас ожидают: {queue.waiting}. Ориентировочное ожидание: {estimateText(queue)}.</p>
    {!account ? <Link className="button primary" to="/login" state={{ from: location.pathname }}>Войти и получить талон</Link>
      : <><button className="button primary" disabled={busy} onClick={issue}>{busy ? 'Выдаём…' : pending ? 'Повторить выдачу' : 'Подтвердить выдачу'}</button>
        {error && <div className="form-error" role="alert"><p>{error.status === 409 ? 'Возможно, у вас уже есть активный талон или услуга больше не принимает заявки.' : error.message}</p>
          {error.status === 0 && <p>Ответ мог потеряться. Повторите выдачу: запрос отправится с тем же ключом.</p>}
          <Link to="/app/tickets">Проверить мои талоны</Link>
          <button className="text-button" onClick={() => { clearIssueKey(sessionStorage, account.id, branchId, serviceId); setPending(false); setError(null) }}>Отменить попытку</button>
        </div>}
      </>}
  </section>
}

function TicketRows({ scope }) {
  const [page, setPage] = useState(0)
  const result = useResource(`/api/v1/tickets?scope=${scope}&page=${page}&size=20`, scope === 'active' ? 15000 : 0)
  return <Resource result={result}>{data => data.items.length ? <>
    <ul className="ticket-list">{data.items.map(ticket => <li key={ticket.id}>
      <Link to={`/app/tickets/${ticket.id}`}><strong className="ticket-badge">{ticket.ticketNumber}</strong><span><strong>{ticket.serviceName}</strong><small>{ticket.organizationName} · {ticket.branchName}</small></span>
        <span><strong>{statusNames[ticket.status] || ticket.status}</strong><small>{localDate(ticket.createdAt, ticket.branchTimezone)} · {ticket.branchTimezone}</small></span></Link>
    </li>)}</ul><PageNav page={page} total={data.total} onChange={setPage} /></>
    : <p className="feedback">{scope === 'active' ? 'Активных талонов нет. Выберите услугу в каталоге.' : 'История талонов пока пуста.'}</p>}</Resource>
}

export function Tickets() {
  const [scope, setScope] = useState('active')
  return <div className="page-shell"><h1>Мои талоны</h1>
    <div className="tab-bar" role="group" aria-label="Список талонов">
      <button className={scope === 'active' ? 'button primary' : 'button secondary'} aria-pressed={scope === 'active'} onClick={() => setScope('active')}>Активные</button>
      <button className={scope === 'history' ? 'button primary' : 'button secondary'} aria-pressed={scope === 'history'} onClick={() => setScope('history')}>История</button>
    </div><TicketRows key={scope} scope={scope} />
    <Link className="button secondary" to="/">Найти услугу</Link>
  </div>
}

export function TicketCard() {
  const { ticketId } = useParams()
  const ticket = useResource(`/api/v1/tickets/${ticketId}`, 15000)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState(null)
  async function cancel() {
    if (!window.confirm('Отменить этот талон?')) return
    setBusy(true)
    setError(null)
    try { await api(`/api/v1/tickets/${ticketId}/cancel`, { method: 'POST' }); ticket.retry() }
    catch (failure) { setError(failure); ticket.retry() }
    finally { setBusy(false) }
  }
  return <div className="page-shell"><Link className="back-link" to="/app/tickets">← Мои талоны</Link>
    <Resource result={ticket}>{data => <><div className="page-heading"><h1>Талон {data.ticketNumber}</h1><span className="page-meta">{data.organizationName} · {data.branchName}</span></div><p className="lead">{data.serviceName}</p>
      <div className="metric-grid"><div className="metric primary"><span>Статус</span><strong className="metric-text">{statusNames[data.status] || data.status}</strong></div>
        <div className="metric"><span>Позиция в очереди</span><strong>{data.queuePosition ?? 'Нет данных'}</strong></div>
        <div className="metric"><span>Ожидание</span><strong className="metric-text">{data.status === 'WAITING' ? estimateText(data) : 'Нет данных'}</strong></div>
        <div className="metric"><span>Окно</span><strong>{data.windowNumber ?? 'Нет данных'}</strong></div></div>
      <p className="hint">Создан: {localDate(data.createdAt, data.branchTimezone)} · {data.branchTimezone}. Операционный день: {data.businessDate}.</p>
      {data.calledAt && <p>Вызван: {localDate(data.calledAt, data.branchTimezone)}</p>}
      {error && <p className="form-error" role="alert">{error.message}</p>}
      <div className="action-row"><button className="button secondary" onClick={ticket.retry}>Обновить</button>
        {['WAITING', 'CALLED'].includes(data.status) && <button className="button danger" disabled={busy} onClick={cancel}>{busy ? 'Отменяем…' : 'Отменить талон'}</button>}
        <Link className="button secondary" to={`/organizations/${data.organizationId}/branches/${data.branchId}/board`}>Табло филиала</Link></div>
      <p className="hint">Карточка обновляется каждые 15 секунд.</p>
    </>}</Resource>
  </div>
}

function utcDate(offset) {
  const date = new Date()
  date.setUTCDate(date.getUTCDate() + offset)
  return date.toISOString().slice(0, 10)
}

export function ClientAnalytics() {
  const [from, setFrom] = useState(utcDate(-29))
  const [to, setTo] = useState(utcDate(0))
  const [period, setPeriod] = useState([from, to])
  const [page, setPage] = useState(0)
  const start = new Date(`${period[0]}T00:00:00Z`)
  const end = new Date(`${period[1]}T00:00:00Z`)
  end.setUTCDate(end.getUTCDate() + 1)
  const valid = end > start && end - start <= 366 * 86400000
  const path = valid ? `/api/v1/analytics/me?from=${encodeURIComponent(start.toISOString())}&to=${encodeURIComponent(end.toISOString())}&page=${page}&size=20` : null
  const result = useResource(path)
  return <div className="page-shell"><h1>Моя аналитика</h1>
    <form className="inline-form" onSubmit={event => { event.preventDefault(); setPage(0); setPeriod([from, to]) }}>
      <label className="field">С даты (UTC)<input type="date" required value={from} onChange={event => setFrom(event.target.value)} /></label>
      <label className="field">По дату включительно (UTC)<input type="date" required value={to} onChange={event => setTo(event.target.value)} /></label>
      <button className="button primary">Показать</button>
    </form>{!valid ? <p className="form-error" role="alert">Период должен быть от 1 до 366 дней.</p> : <Resource result={result}>{data => <>
      <div className="metric-grid"><div className="metric primary"><span>Всего талонов</span><strong>{data.tickets.total}</strong></div>
        <div className="metric"><span>Обслужено</span><strong>{data.tickets.completed}</strong></div>
        <div className="metric"><span>Отменено</span><strong>{data.tickets.cancelled}</strong></div>
        <div className="metric"><span>Среднее ожидание</span><strong className="metric-text">{data.averageWaitSeconds == null ? 'Нет данных' : `${Math.round(data.averageWaitSeconds / 60)} мин`}</strong></div></div>
      <h2>Посещения по дням</h2>{data.visitsByDay.items.length ? <ul className="analytics-days">{data.visitsByDay.items.map((day, index) =>
        <li key={`${day.branchId}-${day.date}-${index}`}><span>{day.date} · {day.branchTimezone}</span>
          <span className="chart-track" aria-hidden="true"><span style={{ width: `${100 * day.count / Math.max(...data.visitsByDay.items.map(item => item.count))}%` }} /></span>
          <strong>{day.count}</strong></li>)}</ul> : <p className="feedback">За выбранный период посещений нет.</p>}
      <PageNav page={page} total={data.visitsByDay.total} onChange={setPage} />
      <h2>Услуги</h2>{data.services.items.length ? <ul className="analytics-days">{data.services.items.map(item =>
        <li key={item.id}><span>{item.name}</span><strong>{item.count}</strong></li>)}</ul> : <p className="feedback">За выбранный период услуг нет.</p>}
    </>}</Resource>}
  </div>
}

export function Profile({ refreshAccount }) {
  const profile = useResource('/api/v1/auth/profile')
  return <div className="page-shell"><h1>Профиль</h1>
    <Resource result={profile}>{data => <ProfileForm key={`${data.displayName}:${data.language}:${data.timezone}`} data={data} refresh={() => { profile.retry(); refreshAccount() }} />}</Resource>
  </div>
}

function ProfileForm({ data, refresh }) {
  const fieldHints = {
    displayName: 'Укажите имя длиной до 255 символов.',
    language: 'Укажите язык в формате ru или ru-RU.',
    timezone: 'Укажите часовой пояс IANA, например Europe/Moscow.',
  }
  const [values, setValues] = useState({ displayName: data.displayName, language: data.language, timezone: data.timezone })
  const [busy, setBusy] = useState(false)
  const [message, setMessage] = useState('')
  const [error, setError] = useState(null)
  async function save(event) {
    event.preventDefault(); setBusy(true); setMessage(''); setError(null)
    try { await api('/api/v1/auth/profile', { method: 'PUT', body: values }); setMessage('Сохранено.'); refresh() }
    catch (failure) { setError(failure) } finally { setBusy(false) }
  }
  return <><p className="lead">{data.email} · {data.emailVerified ? 'Почта подтверждена' : 'Почта не подтверждена'}</p>
    {!data.emailVerified && <Link to="/email/confirm">Подтвердить почту</Link>}
    <form className="profile-form" onSubmit={save}>
      <label className="field">Имя<input required maxLength={255} value={values.displayName} onChange={event => setValues({ ...values, displayName: event.target.value })} aria-invalid={Boolean(error?.fieldErrors?.displayName)} aria-describedby={error?.fieldErrors?.displayName ? 'profile-name-error' : undefined} />
        {error?.fieldErrors?.displayName && <small className="field-error" id="profile-name-error">{fieldHints.displayName}</small>}</label>
      <label className="field">Язык<input required maxLength={16} pattern="[a-z]{2,3}(-[A-Z]{2})?" value={values.language} onChange={event => setValues({ ...values, language: event.target.value })} aria-invalid={Boolean(error?.fieldErrors?.language)} aria-describedby={error?.fieldErrors?.language ? 'profile-language-error' : undefined} />
        {error?.fieldErrors?.language && <small className="field-error" id="profile-language-error">{fieldHints.language}</small>}</label>
      <label className="field">Часовой пояс<input required maxLength={64} value={values.timezone} onChange={event => setValues({ ...values, timezone: event.target.value })} placeholder="Europe/Moscow" aria-invalid={Boolean(error?.fieldErrors?.timezone)} aria-describedby={error?.fieldErrors?.timezone ? 'profile-timezone-error' : undefined} />
        {error?.fieldErrors?.timezone && <small className="field-error" id="profile-timezone-error">{fieldHints.timezone}</small>}</label>
      {error && <p className="form-error" role="alert">{error.message}</p>}{message && <p role="status">{message}</p>}<button className="button primary" disabled={busy}>{busy ? 'Сохраняем…' : 'Сохранить'}</button>
    </form></>
}

export function Notifications() {
  const preferences = useResource('/api/v1/notifications/preferences')
  const telegram = useResource('/api/v1/notifications/telegram')
  const [link, setLink] = useState(null)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  async function telegramAction(action) {
    setBusy(true); setError('')
    try {
      if (action === 'link') setLink(await api('/api/v1/notifications/telegram/link', { method: 'POST' }))
      else { await api('/api/v1/notifications/telegram', { method: 'DELETE' }); setLink(null); telegram.retry(); preferences.retry() }
    } catch (failure) { setError(failure.message) } finally { setBusy(false) }
  }
  return <div className="page-shell"><h1>Уведомления</h1>
    <p className="lead">Выберите события для почты и Telegram. Для доставки канал должен быть подключён.</p>
    <Resource result={telegram}>{data => <section className="card notification-card"><h2>Telegram</h2>
      <p>{data.linked ? `Подключён ${data.username || ''}` : 'Не подключён'}</p>
      {data.linked ? <button className="button secondary" disabled={busy} onClick={() => telegramAction('unlink')}>Отключить</button>
        : <button className="button secondary" disabled={busy} onClick={() => telegramAction('link')}>Получить ссылку для подключения</button>}
      {link && <p><a href={link.url} target="_blank" rel="noopener noreferrer">Открыть бота в Telegram</a> · ссылка действует до {localDate(link.expiresAt, 'Europe/Moscow')} МСК.
        <button className="text-button" onClick={() => { telegram.retry(); preferences.retry() }}>Проверить подключение</button></p>}
      {error && <p className="form-error" role="alert">{error}</p>}
    </section>}</Resource>
    <Resource result={preferences}>{data => <div className="notification-grid">{data.map(item =>
      <PreferenceCard key={`${item.channel}:${item.organizationId || ''}`} initial={item} onSave={preferences.retry} />)}</div>}</Resource>
  </div>
}

function PreferenceCard({ initial, onSave }) {
  const [enabled, setEnabled] = useState(initial.enabled)
  const [selected, setSelected] = useState(initial.events)
  const [busy, setBusy] = useState(false)
  const [message, setMessage] = useState('')
  async function save(event) {
    event.preventDefault(); setBusy(true); setMessage('')
    try {
      await api(`/api/v1/notifications/preferences/${initial.channel}`, {
        method: 'PUT', body: { organizationId: initial.organizationId, enabled, events: selected },
      })
      setMessage('Сохранено.'); onSave()
    } catch (error) { setMessage(error.message) } finally { setBusy(false) }
  }
  return <form className="card notification-card" onSubmit={save}><h2>{initial.channel === 'EMAIL' ? 'Электронная почта' : 'Telegram'}</h2>
    <p>{initial.ready ? 'Канал готов к доставке' : initial.channel === 'EMAIL'
      ? 'Канал не готов: подтвердите почту.' : 'Канал не готов: подключите Telegram.'}</p>
    <label className="check-field"><input type="checkbox" checked={enabled} onChange={event => setEnabled(event.target.checked)} /> Включить уведомления</label>
    <fieldset><legend>События</legend>{Object.entries(events).map(([code, label]) => <label className="check-field" key={code}>
      <input type="checkbox" checked={selected.includes(code)} onChange={event => setSelected(event.target.checked ? [...selected, code] : selected.filter(value => value !== code))} /> {label}
    </label>)}</fieldset>
    {message && <p role="status">{message}</p>}<button className="button primary" disabled={busy || (enabled && !selected.length)}>{busy ? 'Сохраняем…' : 'Сохранить'}</button>
  </form>
}
