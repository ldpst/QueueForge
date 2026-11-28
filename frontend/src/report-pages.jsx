import { useState } from 'react'
import { Link, useParams } from 'react-router'
import { useAllPages } from './admin-pages.jsx'
import { localDate } from './format.js'
import { PageNav, Resource, useResource } from './public-pages.jsx'
import { query, utcRange } from './report-query.js'
import { SystemLinks } from './system-pages.jsx'

const root = '/api/v1/admin/organizations'
const today = () => new Date().toISOString().slice(0, 10)
const monthAgo = () => new Date(Date.now() - 29 * 86400000).toISOString().slice(0, 10)
const number = value => value == null ? 'Нет данных' : new Intl.NumberFormat('ru-RU').format(value)
const minutes = value => value == null ? 'Нет данных' : `${number(Math.round(value / 60))} мин`
const percent = value => value == null ? 'Нет данных' : `${number(Math.round(value * 100))} %`

function ReportDates({ from, to, setFrom, setTo }) {
  return <><label className="field">С даты (UTC)<input type="date" required value={from} onChange={event => setFrom(event.target.value)} /></label>
    <label className="field">По дату включительно (UTC)<input type="date" required value={to} onChange={event => setTo(event.target.value)} /></label></>
}

function Metric({ label, value, primary = false }) {
  return <div className={`metric${primary ? ' primary' : ''}`}><span>{label}</span><strong className="metric-text">{value}</strong></div>
}

function CountList({ title, data, label }) {
  const max = Math.max(1, ...data.items.map(item => item.count))
  return <section className="admin-section"><h2>{title}</h2>{data.items.length
    ? <ul className="analytics-days">{data.items.map((item, index) => <li key={`${item.id || item.branchId}-${item.date || ''}-${item.hour ?? ''}-${index}`}>
      <span>{label(item)}</span><span className="chart-track" aria-hidden="true"><span style={{ width: `${100 * item.count / max}%` }} /></span>
      <strong>{number(item.count)}</strong></li>)}</ul>
    : <p className="feedback">На этой странице записей нет.</p>}</section>
}

export function OrganizationAnalytics() {
  const { organizationId } = useParams()
  const [from, setFrom] = useState(monthAgo)
  const [to, setTo] = useState(today)
  const [filters, setFilters] = useState({ branchId: '', serviceId: '', windowId: '' })
  const [applied, setApplied] = useState({ from: monthAgo(), to: today(), branchId: '', serviceId: '', windowId: '' })
  const [page, setPage] = useState(0)
  const branches = useAllPages(`${root}/${organizationId}/branches`)
  const services = useAllPages(filters.branchId ? `${root}/${organizationId}/branches/${filters.branchId}/services` : null)
  const windows = useAllPages(filters.branchId ? `${root}/${organizationId}/branches/${filters.branchId}/windows` : null)
  const range = utcRange(applied.from, applied.to)
  const path = range ? `${root}/${organizationId}/analytics?${query({ ...range, branchId: applied.branchId, serviceId: applied.serviceId, windowId: applied.windowId, page, size: 20 })}` : null
  const result = useResource(path)
  function apply(event) {
    event.preventDefault()
    if (!utcRange(from, to)) return
    setPage(0)
    setApplied({ from, to, ...filters })
  }
  return <div className="page-shell"><Link className="back-link" to={`/admin/organizations/${organizationId}`}>← Организация</Link>
    <h1>Аналитика организации</h1>
    <p className="lead">Период задаётся в UTC. Дни и часы на графиках показаны во времени каждого филиала.</p>
    <form className="report-filters" onSubmit={apply}><ReportDates from={from} to={to} setFrom={setFrom} setTo={setTo} />
      <label className="field">Филиал<select value={filters.branchId} onChange={event => setFilters({ branchId: event.target.value, serviceId: '', windowId: '' })}>
        <option value="">Все филиалы</option>{branches.items.map(item => <option key={item.id} value={item.id}>{item.name}</option>)}</select></label>
      <label className="field">Услуга<select value={filters.serviceId} disabled={!filters.branchId} onChange={event => setFilters({ ...filters, serviceId: event.target.value })}>
        <option value="">Все услуги</option>{services.items.map(item => <option key={item.id} value={item.id}>{item.code} · {item.name}</option>)}</select></label>
      <label className="field">Окно<select value={filters.windowId} disabled={!filters.branchId} onChange={event => setFilters({ ...filters, windowId: event.target.value })}>
        <option value="">Все окна</option>{windows.items.map(item => <option key={item.id} value={item.id}>Окно {item.number} · {item.name}</option>)}</select></label>
      <button className="button primary">Показать</button></form>
    {branches.error && <p className="form-error" role="alert">Не удалось загрузить филиалы: {branches.error.message}</p>}
    {services.error && <p className="form-error" role="alert">Не удалось загрузить услуги: {services.error.message}</p>}
    {windows.error && <p className="form-error" role="alert">Не удалось загрузить окна: {windows.error.message}</p>}
    {!utcRange(from, to) ? <p className="form-error" role="alert">Выберите период от 1 до 366 дней.</p> :
      <Resource result={result}>{data => <>
        <div className="metric-grid"><Metric label="Всего талонов" value={number(data.tickets.total)} primary />
          <Metric label="Обслужено" value={number(data.tickets.completed)} />
          <Metric label="Ожидает" value={number(data.tickets.waiting)} />
          <Metric label="Уникальных клиентов" value={number(data.distinctClients)} />
          <Metric label="Доля отмен" value={percent(data.cancellationShare)} />
          <Metric label="Доля неявок" value={percent(data.skipShare)} />
          <Metric label="Ожидание, среднее / медиана" value={`${minutes(data.averageWaitSeconds)} / ${minutes(data.medianWaitSeconds)}`} />
          <Metric label="Обслуживание, среднее / медиана" value={`${minutes(data.averageServiceSeconds)} / ${minutes(data.medianServiceSeconds)}`} /></div>
        {data.tickets.total === 0 && <p className="feedback">За выбранный период талонов нет.</p>}
        <CountList title="Филиалы" data={data.branches} label={item => `${item.name} · ${item.branchTimezone}`} />
        <CountList title="Услуги" data={data.services} label={item => `${item.name} · ${item.branchTimezone}`} />
        <CountList title="Пиковые дни" data={data.peakDays} label={item => `${item.date} · ${item.branchTimezone}`} />
        <CountList title="Пиковые часы" data={data.peakHours} label={item => `${item.date}, ${String(item.hour).padStart(2, '0')}:00 · ${item.branchTimezone}`} />
        <section className="admin-section"><h2>Загрузка окон</h2>{data.windows.items.length ? <div className="report-table-wrap"><table className="report-table"><thead><tr>
          <th>Филиал</th><th>Окно</th><th>Открыто</th><th>Обслуживание</th><th>Загрузка</th></tr></thead><tbody>
          {data.windows.items.map(item => <tr key={item.windowId}><td>{branches.items.find(branch => branch.id === item.branchId)?.name || item.branchId}<small>{item.branchTimezone}</small></td>
            <td>{item.windowNumber}</td><td>{minutes(item.openSeconds)}</td><td>{minutes(item.busySeconds)}</td><td>{percent(item.utilization)}</td></tr>)}</tbody></table></div>
          : <p className="feedback">На этой странице окон нет.</p>}</section>
        <PageNav page={page} total={Math.max(data.branches.total, data.services.total, data.peakDays.total, data.peakHours.total, data.windows.total)} onChange={setPage} />
      </>}</Resource>}
  </div>
}

export function AuditPage({ system = false }) {
  const { organizationId } = useParams()
  const [page, setPage] = useState(0)
  const [values, setValues] = useState({ from: monthAgo(), to: today(), actorId: '',
    organizationId: system ? new URLSearchParams(window.location.search).get('organizationId') || '' : '',
    branchId: '', action: '', entityType: '' })
  const [applied, setApplied] = useState(values)
  const branches = useAllPages(!system ? `${root}/${organizationId}/branches` : null)
  const dates = utcRange(applied.from, applied.to, Infinity)
  const endpoint = system ? '/api/v1/system/audit' : `${root}/${organizationId}/audit`
  const path = dates ? `${endpoint}?${query({ ...dates, actorId: applied.actorId, organizationId: system ? applied.organizationId : null,
    branchId: applied.branchId, action: applied.action.trim(), entityType: applied.entityType.trim(), page, size: 20 })}` : null
  const result = useResource(path)
  function field(key, label, rest = {}) {
    return <label className="field" key={key}>{label}<input value={values[key]} maxLength={128} onChange={event => setValues({ ...values, [key]: event.target.value })} {...rest} /></label>
  }
  return <div className="page-shell">{!system && <Link className="back-link" to={`/admin/organizations/${organizationId}`}>← Организация</Link>}
    <h1>Журнал действий</h1>
    {system && <SystemLinks />}
    <form className="report-filters" onSubmit={event => { event.preventDefault(); if (utcRange(values.from, values.to, Infinity)) { setPage(0); setApplied(values) } }}>
      <ReportDates from={values.from} to={values.to} setFrom={value => setValues({ ...values, from: value })} setTo={value => setValues({ ...values, to: value })} />
      {field('actorId', 'ID участника', { placeholder: 'UUID' })}
      {system ? <>{field('organizationId', 'ID организации', { placeholder: 'UUID' })}{field('branchId', 'ID филиала', { placeholder: 'UUID' })}</>
        : <label className="field">Филиал<select value={values.branchId} onChange={event => setValues({ ...values, branchId: event.target.value })}>
          <option value="">Все филиалы</option>{branches.items.map(item => <option key={item.id} value={item.id}>{item.name}</option>)}</select></label>}
      {field('action', 'Действие')}{field('entityType', 'Тип объекта')}
      <button className="button primary">Применить фильтры</button></form>
    {!utcRange(values.from, values.to, Infinity) ? <p className="form-error" role="alert">Выберите корректный период.</p> :
      <Resource result={result}>{data => <>{data.items.length ? <div className="admin-stack">{data.items.map(item => <article className="admin-item" key={item.id}>
        <strong>{item.action} · {item.entityType}</strong><span>{localDate(item.createdAt, 'UTC')} UTC · объект {item.entityId || 'Нет данных'}</span>
        <span>Участник: {item.actorId || 'система'}{system && ` · организация: ${item.organizationId || 'Нет данных'}`}{item.branchId && ` · филиал: ${item.branchId}`}</span>
        {(item.payload || item.oldData || item.newData) && <details className="audit-payload"><summary>Изменения</summary>
          {item.payload && <><h3>Данные события</h3><pre>{item.payload}</pre></>}
          {item.oldData && <><h3>Было</h3><pre>{item.oldData}</pre></>}
          {item.newData && <><h3>Стало</h3><pre>{item.newData}</pre></>}</details>}</article>)}</div>
        : <p className="feedback">Записей за выбранный период нет.</p>}
        <PageNav page={page} total={data.total} onChange={setPage} /></>}</Resource>}
  </div>
}
