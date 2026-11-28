import { useEffect, useState } from 'react'
import { Link, useParams } from 'react-router'
import { api } from './api.js'
import { estimateText, localDate } from './format.js'
import { IssueTicket } from './client-pages.jsx'

function useDebounced(value) {
  const [stable, setStable] = useState(value)
  useEffect(() => {
    const timer = setTimeout(() => setStable(value), 250)
    return () => clearTimeout(timer)
  }, [value])
  return stable
}

export function useResource(path, interval = 0) {
  const [state, setState] = useState({ data: null, error: null, loading: true })
  const [version, setVersion] = useState(0)
  useEffect(() => {
    if (!path) return
    const controller = new AbortController()
    setState(current => ({ ...current, loading: current.data == null, error: null }))
    api(path, { signal: controller.signal })
      .then(data => setState({ data, error: null, loading: false }))
      .catch(error => {
        if (error.name !== 'AbortError') setState(current => ({ ...current, error, loading: false }))
      })
    return () => controller.abort()
  }, [path, version])
  useEffect(() => {
    if (!interval) return
    const timer = setInterval(() => setVersion(value => value + 1), interval)
    return () => clearInterval(timer)
  }, [interval])
  return { ...state, retry: () => setVersion(value => value + 1) }
}

export function Resource({ result, children }) {
  if (result.loading) return <p className="feedback" role="status">Загружаем данные…</p>
  if (result.error) return <div className="feedback error" role="alert"><p>{result.error.message}</p><button className="button secondary" onClick={result.retry}>Повторить</button></div>
  return children(result.data)
}

export function PageNav({ page, total, size = 20, onChange }) {
  const count = Math.ceil(total / size)
  if (count <= 1) return null
  return <nav className="page-nav" aria-label="Страницы списка">
    <button className="button secondary" disabled={page === 0} onClick={() => onChange(page - 1)}>Назад</button>
    <span>Страница {page + 1} из {count}</span>
    <button className="button secondary" disabled={page + 1 >= count} onClick={() => onChange(page + 1)}>Далее</button>
  </nav>
}

function SearchBox({ value, onChange, label }) {
  return <label className="search-box"><span>{label}</span>
    <input type="search" value={value} maxLength={100} onChange={event => onChange(event.target.value)} placeholder="Введите название" />
  </label>
}

export function Home() {
  const [query, setQuery] = useState('')
  const [page, setPage] = useState(0)
  const stable = useDebounced(query.trim())
  const result = useResource(`/api/v1/organizations?q=${encodeURIComponent(stable)}&page=${page}&size=12`)
  return <div className="page-shell catalog-page">
    <div className="catalog-heading"><h1 id="organizations-title">Организации</h1>
      <Link className="button secondary" to="/app/tickets">Мои талоны <span aria-hidden="true">↗</span></Link></div>
    <div className="catalog-layout"><section className="catalog-results" aria-labelledby="organizations-title">
      <SearchBox label="Поиск организации" value={query} onChange={value => { setQuery(value); setPage(0) }} />
      <Resource result={result}>{data => <><div className="results-count" role="status">Найдено организаций: {data.total}</div>{data.items.length ? <>
        <div className="card-grid">{data.items.map(item => <Link className="card card-link" key={item.id} to={`/organizations/${item.id}`}>
          <div className="card-heading"><span className="card-icon" aria-hidden="true">{item.name.slice(0, 1).toUpperCase()}</span><h2>{item.name}</h2></div><p>{item.description || 'Филиалы и услуги организации'}</p>
          <span className="card-action">Смотреть филиалы <span aria-hidden="true">↗</span></span>
        </Link>)}</div><PageNav page={page} size={12} total={data.total} onChange={setPage} />
      </> : <p className="feedback">Организации не найдены. Попробуйте другой запрос.</p>}</>}</Resource>
    </section><aside className="catalog-guide"><h2>Как получить талон</h2>
      <ol><li>Выберите организацию и ближайший филиал.</li><li>Найдите услугу и посмотрите время ожидания.</li><li>Войдите в аккаунт и подтвердите выдачу талона.</li></ol>
      <p>Очередь и табло можно посмотреть без регистрации.</p>
      <Link className="guide-link" to="/app/notifications">Настроить уведомления <span aria-hidden="true">↗</span></Link>
    </aside></div>
  </div>
}

export function Organization() {
  const { organizationId } = useParams()
  const [query, setQuery] = useState('')
  const [page, setPage] = useState(0)
  const stable = useDebounced(query.trim())
  const info = useResource(`/api/v1/organizations/${organizationId}`)
  const branches = useResource(`/api/v1/organizations/${organizationId}/branches?q=${encodeURIComponent(stable)}&page=${page}&size=12`)
  return <div className="page-shell"><Link className="back-link" to="/">← Каталог</Link>
    <Resource result={info}>{data => <><h1>{data.name}</h1><p className="lead">{data.description || 'Выберите филиал, чтобы увидеть услуги и табло.'}</p></>}</Resource>
    <section className="content-section"><div className="section-heading"><h2>Филиалы</h2></div>
      <SearchBox label="Поиск филиала" value={query} onChange={value => { setQuery(value); setPage(0) }} />
      <Resource result={branches}>{data => data.items.length ? <><div className="card-grid">{data.items.map(item =>
        <Link className="card card-link" key={item.id} to={`/organizations/${organizationId}/branches/${item.id}`}>
          <h3>{item.name}</h3>
          <p>{item.address || 'Адрес не указан'}</p><span className="muted">{item.timezone}</span>
          <span className="card-action">Открыть филиал <span aria-hidden="true">↗</span></span>
        </Link>)}</div><PageNav page={page} size={12} total={data.total} onChange={setPage} /></>
        : <p className="feedback">Филиалы не найдены.</p>}</Resource>
    </section>
  </div>
}

export function Branch() {
  const { organizationId, branchId } = useParams()
  const [query, setQuery] = useState('')
  const [page, setPage] = useState(0)
  const stable = useDebounced(query.trim())
  const root = `/api/v1/organizations/${organizationId}/branches/${branchId}`
  const info = useResource(root)
  const services = useResource(`${root}/services?q=${encodeURIComponent(stable)}&page=${page}&size=12`)
  return <div className="page-shell"><Link className="back-link" to={`/organizations/${organizationId}`}>← Филиалы</Link>
    <Resource result={info}>{data => <><div className="page-heading"><h1>{data.name}</h1><span className="page-meta">Филиал · {data.timezone}</span></div>
      <p className="lead">{data.address || 'Адрес не указан'}</p></>}</Resource>
    <div className="callout"><div><strong>Текущее табло</strong><p>Вызванные номера, окна и ожидающие талоны обновляются автоматически.</p></div>
      <Link className="button light" to={`/organizations/${organizationId}/branches/${branchId}/board`}>Смотреть табло</Link></div>
    <section className="content-section"><div className="section-heading"><h2>Услуги</h2></div>
      <SearchBox label="Поиск услуги" value={query} onChange={value => { setQuery(value); setPage(0) }} />
      <Resource result={services}>{data => data.items.length ? <><div className="card-grid">{data.items.map(item =>
        <Link className="card card-link" key={item.id} to={`/organizations/${organizationId}/branches/${branchId}/services/${item.id}`}>
          <div className="card-heading"><h3>{item.name}</h3><span className="service-code">{item.code}</span></div><p>{item.description || 'Информация об очереди и ожидании'}</p>
          <span className="card-action">Смотреть очередь <span aria-hidden="true">↗</span></span>
        </Link>)}</div><PageNav page={page} size={12} total={data.total} onChange={setPage} /></>
        : <p className="feedback">Услуги не найдены.</p>}</Resource>
    </section>
  </div>
}

export function ServiceQueue({ account }) {
  const { organizationId, branchId, serviceId } = useParams()
  const root = `/api/v1/organizations/${organizationId}/branches/${branchId}`
  const branch = useResource(root)
  const info = useResource(`${root}/services/${serviceId}`)
  const queue = useResource(`${root}/services/${serviceId}/queue`, 15000)
  return <div className="page-shell"><Link className="back-link" to={`/organizations/${organizationId}/branches/${branchId}`}>← Услуги</Link>
    <Resource result={info}>{data => <><div className="page-heading"><h1>{data.name}</h1><span className="page-meta">Услуга · {data.code}</span></div>
      <p className="lead">{data.description || 'Состояние очереди обновляется автоматически.'}</p></>}</Resource>
    <Resource result={queue}>{data => <><div className="metric-grid">
      <div className="metric primary"><span>Ожидают</span><strong>{data.waiting}</strong></div>
      <div className="metric"><span>Вызваны</span><strong>{data.called}</strong></div>
      <div className="metric"><span>Обслуживаются</span><strong>{data.inService}</strong></div>
      <div className="metric"><span>Ориентировочное ожидание</span><strong className="metric-text">{estimateText(data)}</strong></div>
    </div><div className="queue-meta"><span>Операционный день: {data.businessDate}</span>
      <span>Последний вызванный: {data.lastCalledTicketNumber || 'Нет данных'}</span>
      <span>Обновлено: {branch.data ? `${localDate(data.asOf, branch.data.timezone)} ${branch.data.timezone}` : 'загружаем часовой пояс'}</span></div>
      <p className="hint">Оценка приблизительная и может измениться при новых талонах или загрузке общих окон.</p>
      <button className="button secondary" onClick={queue.retry}>Обновить</button>
      <IssueTicket account={account} branchId={branchId} serviceId={serviceId} queue={data} />
    </>}</Resource>
  </div>
}

const windowStatus = { OPEN: 'Открыто', PAUSED: 'Пауза', CLOSED: 'Закрыто' }

export function Board() {
  const { organizationId, branchId } = useParams()
  const [page, setPage] = useState(0)
  const board = useResource(`/api/v1/organizations/${organizationId}/branches/${branchId}/board?page=${page}&size=20`, 15000)
  return <div className="page-shell board-page"><Link className="back-link" to={`/organizations/${organizationId}/branches/${branchId}`}>← К услугам</Link>
    <h1>Табло очереди</h1>
    <Resource result={board}>{data => <><p className="lead">{data.branchName} · {data.businessDate} · {data.branchTimezone}</p>
      <div className="board-grid"><section className="board-panel"><h2>Окна</h2>
        {data.windows.items.length ? <ul className="board-list">{data.windows.items.map(item => <li key={item.windowId}>
          <div><strong>Окно {item.number}</strong><span className="muted">{item.name || windowStatus[item.status] || item.status}</span></div>
          <span className={item.currentTicketNumber ? 'ticket-badge' : 'muted'}>{item.currentTicketNumber || windowStatus[item.status] || item.status}</span>
        </li>)}</ul> : <p className="empty">Окна пока не добавлены.</p>}</section>
        <section className="board-panel"><h2>Ожидают вызова</h2>
          {data.waitingTickets.items.length ? <ul className="board-list">{data.waitingTickets.items.map((item, index) => <li key={`${item.ticketNumber}-${index}`}>
            <strong className="ticket-badge muted-badge">{item.ticketNumber}</strong><span>{item.serviceName}</span>
          </li>)}</ul> : <p className="empty">В очереди пока никого нет.</p>}</section>
      </div><section className="content-section"><h2>Услуги</h2><div className="service-lines">{data.services.items.map(item =>
        <div key={item.serviceId}><span>{item.name}</span><strong>{item.waitingCount} ожидают</strong></div>)}</div></section>
      <div className="board-footer"><span>Обновлено: {localDate(data.asOf, data.branchTimezone)}</span><button className="button secondary" onClick={board.retry}>Обновить</button></div>
      <PageNav page={page} total={Math.max(data.services.total, data.windows.total, data.waitingTickets.total)} onChange={setPage} />
    </>}</Resource>
  </div>
}
