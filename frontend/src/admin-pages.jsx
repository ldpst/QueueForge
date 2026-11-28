import { useEffect, useId, useState } from 'react'
import { Link, useNavigate, useParams } from 'react-router'
import { api } from './api.js'
import { PageNav, Resource, useResource } from './public-pages.jsx'
import { collectPages } from './collect-pages.js'

const orgBase = '/api/v1/admin/organizations'
const branchStatus = { ACTIVE: 'Работает', DISABLED: 'Отключён' }
const windowStatus = { OPEN: 'Открыто', PAUSED: 'Пауза', CLOSED: 'Закрыто' }

function useAction() {
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState(null)
  const [message, setMessage] = useState('')
  async function run(task, done) {
    setBusy(true); setError(null); setMessage('')
    try {
      const result = await task()
      setMessage('Сохранено.')
      done?.(result)
      return result
    } catch (failure) { setError(failure); return null }
    finally { setBusy(false) }
  }
  return { busy, error, message, run }
}

function ActionFeedback({ action }) {
  return <>{action.error && <p className="form-error" role="alert">{action.error.message}</p>}
    {action.message && <p className="success-note" role="status">{action.message}</p>}</>
}

function Field({ label, name, value, onChange, error, ...rest }) {
  const errorId = useId()
  return <label className="field"><span>{label}</span><input name={name} value={value ?? ''}
    onChange={event => onChange(event.target.value)} aria-invalid={Boolean(error)} aria-describedby={error ? errorId : undefined} {...rest} />
    {error && <small className="field-error" id={errorId}>{error}</small>}</label>
}

export function useAllPages(path, interval = 0) {
  const [state, setState] = useState({ items: [], loading: true, error: null })
  const [version, setVersion] = useState(0)
  useEffect(() => {
    let active = true
    const controller = new AbortController()
    if (!path) { setState({ items: [], loading: false, error: null }); return () => {} }
    async function load() {
      try {
        const items = await collectPages(page => api(`${path}?page=${page}&size=100`, { signal: controller.signal }))
        if (active) setState({ items, loading: false, error: null })
      } catch (error) { if (active && error.name !== 'AbortError') setState({ items: [], loading: false, error }) }
    }
    setState(current => ({ ...current, loading: current.items.length === 0, error: null }))
    load()
    return () => { active = false; controller.abort() }
  }, [path, version])
  useEffect(() => {
    if (!interval) return
    const timer = setInterval(() => setVersion(value => value + 1), interval)
    return () => clearInterval(timer)
  }, [interval])
  return { ...state, retry: () => setVersion(value => value + 1) }
}

export function Organizations({ account, refreshAccount }) {
  const [page, setPage] = useState(0)
  const [values, setValues] = useState({ name: '', description: '' })
  const list = useResource(`${orgBase}?page=${page}&size=20`)
  const action = useAction()
  const navigate = useNavigate()
  async function create(event) {
    event.preventDefault()
    await action.run(() => api(orgBase, { method: 'POST', body: values }), result => {
      refreshAccount(); navigate(`/admin/organizations/${result.id}`)
    })
  }
  return <div className="page-shell"><h1>Организации</h1>
    <Resource result={list}>{data => data.items.length ? <><div className="card-grid">{data.items.map(item =>
      <Link className="card card-link" key={item.id} to={`/admin/organizations/${item.id}`}>
        <h2>{item.name}</h2><p>{item.description || 'Описание не задано'}</p>
        <span className="muted">{item.ready ? 'Готова к выдаче талонов' : 'Требуется настройка'}</span>
        <span className="card-action">Управлять ↗</span></Link>)}</div>
      <PageNav page={page} total={data.total} onChange={setPage} /></>
      : <p className="feedback">У вас пока нет организаций.</p>}</Resource>
    <section className="admin-section"><h2>Создать организацию</h2>
      {!account.emailVerified ? <p className="feedback">Сначала <Link to="/email/confirm">подтвердите e-mail</Link> учетной записи.</p>
        : <form className="admin-form" onSubmit={create}>
          <Field label="Название" name="name" required maxLength={255} value={values.name}
            onChange={name => setValues({ ...values, name })} error={action.error?.fieldErrors?.name} />
          <Field label="Описание" name="description" maxLength={2000} value={values.description}
            onChange={description => setValues({ ...values, description })} />
          <ActionFeedback action={action} /><button className="button primary" disabled={action.busy}>Создать</button>
        </form>}</section>
  </div>
}

export function OrganizationAdmin() {
  const { organizationId } = useParams()
  const root = `${orgBase}/${organizationId}`
  const info = useResource(root)
  const [page, setPage] = useState(0)
  const branches = useResource(`${root}/branches?page=${page}&size=20`)
  const [values, setValues] = useState({ name: '', address: '', timezone: 'Europe/Moscow' })
  const action = useAction()
  const navigate = useNavigate()
  async function createBranch(event) {
    event.preventDefault()
    await action.run(() => api(`${root}/branches`, { method: 'POST', body: values }), created => {
      info.retry(); branches.retry(); navigate(`/admin/organizations/${organizationId}/branches/${created.id}`)
    })
  }
  return <div className="page-shell"><Link className="back-link" to="/admin/organizations">← Организации</Link>
    <Resource result={info}>{data => <><div className="page-heading"><h1>{data.name}</h1><span className="page-meta">Организация · {data.status}</span></div>
      <p className="lead">{data.description || 'Описание не задано'}</p>
      <p className={data.ready ? 'success-note' : 'feedback'} role="status">{data.ready
        ? 'Готова к выдаче талонов.'
        : 'Настройка не завершена: нужен активный филиал, активная услуга и её назначение окну.'}</p>
      <OrganizationEdit data={data} root={root} onSaved={info.retry} />
    </>}</Resource>
    <div className="action-row"><Link className="button secondary" to={`/admin/organizations/${organizationId}/staff`}>Сотрудники</Link>
      <Link className="button secondary" to={`/admin/organizations/${organizationId}/analytics`}>Аналитика</Link>
      <Link className="button secondary" to={`/admin/organizations/${organizationId}/audit`}>Журнал действий</Link>
      <button className="button secondary" onClick={() => { info.retry(); branches.retry() }}>Обновить готовность</button></div>
    <section className="admin-section"><h2>Филиалы</h2><Resource result={branches}>{data => data.items.length ? <>
      <div className="card-grid">{data.items.map(item => <Link className="card card-link" key={item.id}
        to={`/admin/organizations/${organizationId}/branches/${item.id}`}><h3>{item.name}</h3>
        <p>{item.address}</p><span className="muted">{branchStatus[item.status] || item.status} · {item.timezone}</span>
        <span className="card-action">Настроить ↗</span></Link>)}</div>
      <PageNav page={page} total={data.total} onChange={setPage} /></>
      : <p className="feedback">Добавьте первый филиал.</p>}</Resource></section>
    <section className="admin-section"><h2>Новый филиал</h2><form className="admin-form" onSubmit={createBranch}>
      <Field label="Название" name="name" required maxLength={255} value={values.name} onChange={name => setValues({ ...values, name })} error={action.error?.fieldErrors?.name} />
      <Field label="Адрес" name="address" required maxLength={500} value={values.address} onChange={address => setValues({ ...values, address })} />
      <Field label="Часовой пояс IANA" name="timezone" required maxLength={64} value={values.timezone} onChange={timezone => setValues({ ...values, timezone })} error={action.error?.fieldErrors?.timezone} />
      <ActionFeedback action={action} /><button className="button primary" disabled={action.busy}>Добавить филиал</button>
    </form></section>
  </div>
}

function OrganizationEdit({ data, root, onSaved }) {
  const [values, setValues] = useState({ name: data.name, description: data.description || '' })
  const action = useAction()
  return <details className="admin-details"><summary>Изменить организацию</summary>
    <form className="admin-form" onSubmit={event => { event.preventDefault(); action.run(() => api(root, { method: 'PUT', body: values }), onSaved) }}>
      <Field label="Название" name="name" required maxLength={255} value={values.name} onChange={name => setValues({ ...values, name })} error={action.error?.fieldErrors?.name} />
      <Field label="Описание" name="description" maxLength={2000} value={values.description} onChange={description => setValues({ ...values, description })} />
      <ActionFeedback action={action} /><button className="button primary" disabled={action.busy}>Сохранить</button>
    </form></details>
}

export function BranchAdmin() {
  const { organizationId, branchId } = useParams()
  const root = `${orgBase}/${organizationId}/branches/${branchId}`
  const info = useResource(root)
  const services = useAllPages(`${root}/services`)
  const windows = useAllPages(`${root}/windows`)
  const memberships = useAllPages(`${orgBase}/${organizationId}/memberships`)
  const [serviceValues, setServiceValues] = useState({ code: '', name: '', description: '', avgServiceTimeMinutes: '' })
  const [windowValues, setWindowValues] = useState({ number: '', name: '' })
  const serviceAction = useAction()
  const windowAction = useAction()
  const refresh = () => { info.retry(); services.retry(); windows.retry() }
  async function createService(event) {
    event.preventDefault()
    const body = { ...serviceValues, avgServiceTimeMinutes: serviceValues.avgServiceTimeMinutes ? Number(serviceValues.avgServiceTimeMinutes) : null }
    await serviceAction.run(() => api(`${root}/services`, { method: 'POST', body }), () => {
      setServiceValues({ code: '', name: '', description: '', avgServiceTimeMinutes: '' }); services.retry()
    })
  }
  async function createWindow(event) {
    event.preventDefault()
    await windowAction.run(() => api(`${root}/windows`, { method: 'POST', body: { number: Number(windowValues.number), name: windowValues.name } }), () => {
      setWindowValues({ number: '', name: '' }); windows.retry()
    })
  }
  return <div className="page-shell"><Link className="back-link" to={`/admin/organizations/${organizationId}`}>← Организация</Link>
    <Resource result={info}>{data => <><div className="page-heading"><h1>{data.name}</h1><span className="page-meta">Филиал · {branchStatus[data.status] || data.status}</span></div>
      <p className="lead">{data.address} · {data.timezone}</p>
      <BranchEdit data={data} root={root} onSaved={refresh} /></>}</Resource>
    <div className="action-row"><button className="button secondary" onClick={refresh}>Обновить</button>
      <Link className="button secondary" to={`/admin/organizations/${organizationId}/staff`}>Сотрудники</Link></div>
    <section className="admin-section"><h2>Услуги</h2>
      {services.loading ? <p role="status">Загружаем…</p> : services.error ? <p className="form-error" role="alert">{services.error.message}</p>
        : services.items.length ? <div className="admin-stack">{services.items.map(item =>
          <ServiceEditor key={item.id} item={item} root={root} onSaved={services.retry} />)}</div>
          : <p className="feedback">Добавьте первую услугу.</p>}
      <details className="admin-details"><summary>Добавить услугу</summary><form className="admin-form" onSubmit={createService}>
        <Field label="Код" name="code" required maxLength={32} pattern="[A-Za-z0-9_-]{1,32}" value={serviceValues.code} onChange={code => setServiceValues({ ...serviceValues, code })} error={serviceAction.error?.fieldErrors?.code} />
        <Field label="Название" name="name" required maxLength={255} value={serviceValues.name} onChange={name => setServiceValues({ ...serviceValues, name })} />
        <Field label="Описание" name="description" maxLength={2000} value={serviceValues.description} onChange={description => setServiceValues({ ...serviceValues, description })} />
        <Field label="Средняя длительность, мин" name="avgServiceTimeMinutes" type="number" min="1" value={serviceValues.avgServiceTimeMinutes} onChange={avgServiceTimeMinutes => setServiceValues({ ...serviceValues, avgServiceTimeMinutes })} />
        <ActionFeedback action={serviceAction} /><button className="button primary" disabled={serviceAction.busy}>Добавить услугу</button>
      </form></details>
    </section>
    <section className="admin-section"><h2>Окна</h2>
      {windows.loading ? <p role="status">Загружаем…</p> : windows.error ? <p className="form-error" role="alert">{windows.error.message}</p>
        : windows.items.length ? <div className="admin-stack">{windows.items.map(item =>
          <WindowEditor key={item.id} item={item} root={root} services={services.items} memberships={memberships.items.filter(member => member.role === 'OPERATOR' && member.branchId === branchId && member.status === 'ACTIVE')} onSaved={refresh} />)}</div>
          : <p className="feedback">Добавьте первое окно и назначьте ему услуги.</p>}
      <details className="admin-details"><summary>Добавить окно</summary><form className="admin-form" onSubmit={createWindow}>
        <Field label="Номер" name="number" type="number" required min="1" value={windowValues.number} onChange={number => setWindowValues({ ...windowValues, number })} error={windowAction.error?.fieldErrors?.number} />
        <Field label="Название" name="name" maxLength={255} value={windowValues.name} onChange={name => setWindowValues({ ...windowValues, name })} />
        <ActionFeedback action={windowAction} /><button className="button primary" disabled={windowAction.busy}>Добавить окно</button>
      </form></details>
    </section>
  </div>
}

function BranchEdit({ data, root, onSaved }) {
  const [values, setValues] = useState({ name: data.name, address: data.address, timezone: data.timezone })
  const action = useAction()
  const statusAction = useAction()
  return <details className="admin-details"><summary>Настройки филиала</summary>
    <form className="admin-form" onSubmit={event => { event.preventDefault(); action.run(() => api(root, { method: 'PUT', body: values }), onSaved) }}>
      <Field label="Название" name="name" required maxLength={255} value={values.name} onChange={name => setValues({ ...values, name })} error={action.error?.fieldErrors?.name} />
      <Field label="Адрес" name="address" required maxLength={500} value={values.address} onChange={address => setValues({ ...values, address })} />
      <Field label="Часовой пояс IANA" name="timezone" required maxLength={64} value={values.timezone} onChange={timezone => setValues({ ...values, timezone })} error={action.error?.fieldErrors?.timezone} />
      <ActionFeedback action={action} /><button className="button primary" disabled={action.busy}>Сохранить</button>
    </form><div className="action-row"><button className="button secondary" disabled={statusAction.busy} onClick={() => statusAction.run(() => api(`${root}/status`, { method: 'PUT', body: { status: data.status === 'ACTIVE' ? 'DISABLED' : 'ACTIVE' } }), onSaved)}>
      {data.status === 'ACTIVE' ? 'Отключить филиал' : 'Включить филиал'}</button></div><ActionFeedback action={statusAction} />
  </details>
}

function ServiceEditor({ item, root, onSaved }) {
  const [values, setValues] = useState({ code: item.code, name: item.name, description: item.description || '', avgServiceTimeMinutes: item.avgServiceTimeMinutes || '' })
  const action = useAction()
  const statusAction = useAction()
  return <details className="admin-details"><summary><strong>{item.code} · {item.name}</strong> · {item.active ? 'Активна' : 'Отключена'}</summary>
    <form className="admin-form" onSubmit={event => { event.preventDefault(); action.run(() => api(`${root}/services/${item.id}`, { method: 'PUT', body: { ...values, avgServiceTimeMinutes: values.avgServiceTimeMinutes ? Number(values.avgServiceTimeMinutes) : null } }), onSaved) }}>
      <Field label="Код" name="code" required maxLength={32} pattern="[A-Za-z0-9_-]{1,32}" value={values.code} onChange={code => setValues({ ...values, code })} error={action.error?.fieldErrors?.code} />
      <Field label="Название" name="name" required maxLength={255} value={values.name} onChange={name => setValues({ ...values, name })} />
      <Field label="Описание" name="description" maxLength={2000} value={values.description} onChange={description => setValues({ ...values, description })} />
      <Field label="Средняя длительность, мин" name="avgServiceTimeMinutes" type="number" min="1" value={values.avgServiceTimeMinutes} onChange={avgServiceTimeMinutes => setValues({ ...values, avgServiceTimeMinutes })} />
      <ActionFeedback action={action} /><button className="button primary" disabled={action.busy}>Сохранить услугу</button>
    </form><div className="action-row"><button className="button secondary" disabled={statusAction.busy} onClick={() => statusAction.run(() => api(`${root}/services/${item.id}/active`, { method: 'PUT', body: { active: !item.active } }), onSaved)}>
      {item.active ? 'Отключить услугу' : 'Включить услугу'}</button></div><ActionFeedback action={statusAction} />
  </details>
}

function WindowEditor({ item, root, services, memberships, onSaved }) {
  const path = `${root}/windows/${item.id}`
  const assignedServices = useResource(`${path}/services`)
  const [selected, setSelected] = useState(null)
  const [status, setStatus] = useState(item.status)
  const [reason, setReason] = useState('')
  const serviceAction = useAction()
  const statusAction = useAction()
  useEffect(() => { if (assignedServices.data && selected === null) setSelected(assignedServices.data) }, [assignedServices.data, selected])
  return <details className="admin-details"><summary><strong>Окно {item.number} · {item.name || 'Без названия'}</strong> · {windowStatus[item.status] || item.status}</summary>
    <div className="admin-form"><label className="field">Статус<select value={status} onChange={event => setStatus(event.target.value)}>
      {Object.entries(windowStatus).map(([value, label]) => <option key={value} value={value}>{label}</option>)}</select></label>
      <Field label="Причина изменения" name="reason" maxLength={500} value={reason} onChange={setReason} />
      <ActionFeedback action={statusAction} /><button className="button secondary" disabled={statusAction.busy || status === item.status} onClick={() => statusAction.run(() => api(`${path}/status`, { method: 'PUT', body: { status, reason } }), onSaved)}>Изменить статус</button></div>
    <h3>Услуги окна</h3><Resource result={assignedServices}>{() => <div className="admin-form">
      {services.map(service => <label className="check-field" key={service.id}><input type="checkbox" checked={selected?.includes(service.id) || false}
        onChange={event => setSelected(current => event.target.checked ? [...(current || []), service.id] : (current || []).filter(id => id !== service.id))} /> {service.code} · {service.name}</label>)}
      {!services.length && <p>Сначала добавьте услугу.</p>}
      <ActionFeedback action={serviceAction} /><button className="button primary" disabled={serviceAction.busy || !services.length} onClick={() => serviceAction.run(() => api(`${path}/services`, { method: 'PUT', body: { serviceIds: selected || [] } }), () => { assignedServices.retry(); onSaved() })}>Сохранить услуги окна</button>
    </div>}</Resource>
    <OperatorAssignment path={`${path}/operator`} memberships={memberships} onSaved={onSaved} />
  </details>
}

function OperatorAssignment({ path, memberships, onSaved }) {
  const [assignment, setAssignment] = useState(undefined)
  const [membershipId, setMembershipId] = useState('')
  const action = useAction()
  async function refresh() {
    try { setAssignment(await api(path)) }
    catch (error) { setAssignment(error.status === 404 ? null : { error: error.message }) }
  }
  useEffect(() => { refresh() }, [path])
  return <section className="assignment-box"><h3>Оператор окна</h3>
    {assignment === undefined ? <p role="status">Проверяем назначение…</p>
      : assignment?.error ? <p className="form-error" role="alert">{assignment.error}</p>
        : <p>{assignment ? `Назначен ${memberships.find(member => member.id === assignment.membershipId)?.email || assignment.userId}` : 'Не назначен'}</p>}
    {assignment && !assignment.error ? <button className="button secondary" disabled={action.busy} onClick={() => action.run(() => api(path, { method: 'DELETE' }), () => { refresh(); onSaved() })}>Снять назначение</button>
      : <div className="inline-form"><label className="field">Членство оператора<select value={membershipId} onChange={event => setMembershipId(event.target.value)}>
        <option value="">Выберите</option>{memberships.map(member => <option key={member.id} value={member.id}>{member.displayName} · {member.email}</option>)}</select></label>
        <button className="button secondary" disabled={!membershipId || action.busy} onClick={() => action.run(() => api(path, { method: 'POST', body: { membershipId } }), () => { refresh(); onSaved() })}>Назначить</button></div>}
    {!memberships.length && <p className="hint">Сначала добавьте оператора по почте в разделе сотрудников организации.</p>}
    <ActionFeedback action={action} />
  </section>
}

export function OrganizationStaff({ account }) {
  const { organizationId } = useParams()
  const root = `${orgBase}/${organizationId}`
  const branches = useAllPages(`${root}/branches`)
  const memberships = useAllPages(`${root}/memberships`)
  const [values, setValues] = useState({ email: '', branchId: '' })
  const action = useAction()
  const branchName = branchId => branchId ? branches.items.find(branch => branch.id === branchId)?.name || branchId : 'Вся организация'
  async function addOperator(event) {
    event.preventDefault()
    await action.run(() => api(`${root}/operators`, { method: 'POST', body: values }), () => {
      setValues({ email: '', branchId: '' }); memberships.retry()
    })
  }
  return <div className="page-shell"><Link className="back-link" to={`/admin/organizations/${organizationId}`}>← Организация</Link>
    <h1>Сотрудники</h1>
    <p className="lead">Добавьте зарегистрированного пользователя с подтверждённой почтой. Доступ оператора появится сразу.</p>
    <section className="admin-section"><h2>Добавить оператора</h2><form className="admin-form" onSubmit={addOperator}>
      <Field label="E-mail" name="email" type="email" required maxLength={320} value={values.email} onChange={email => setValues({ ...values, email })} error={action.error?.fieldErrors?.email} />
      <label className="field">Филиал<select required value={values.branchId} onChange={event => setValues({ ...values, branchId: event.target.value })}>
        <option value="">Выберите филиал</option>{branches.items.filter(branch => branch.status === 'ACTIVE').map(branch => <option key={branch.id} value={branch.id}>{branch.name}</option>)}</select>
        {action.error?.fieldErrors?.branchId && <small className="field-error">{action.error.fieldErrors.branchId}</small>}</label>
      {branches.error && <p className="form-error" role="alert">{branches.error.message}</p>}
      <ActionFeedback action={action} /><button className="button primary" disabled={action.busy || !values.branchId}>Добавить оператора</button>
    </form></section>
    <section className="admin-section"><h2>Сотрудники организации</h2>
      {memberships.loading ? <p role="status">Загружаем…</p> : memberships.error ? <p className="form-error" role="alert">{memberships.error.message}</p>
        : memberships.items.length ? <div className="admin-stack">{memberships.items.map(item => <MembershipRow key={item.id} item={item} root={root} branchName={branchName} currentUserId={account.id} onSaved={memberships.retry} />)}</div>
          : <p className="feedback">Сотрудников пока нет.</p>}</section>
  </div>
}

function MembershipRow({ item, root, branchName, currentUserId, onSaved }) {
  const action = useAction()
  return <div className="admin-item"><strong>{item.displayName} · {item.email}</strong><span>{item.role} · {branchName(item.branchId)} · {item.status}</span>
    {item.status === 'ACTIVE' && item.userId !== currentUserId && <button className="button danger" disabled={action.busy} onClick={() => { if (window.confirm('Отозвать доступ сотрудника?')) action.run(() => api(`${root}/memberships/${item.id}/revoke`, { method: 'POST' }), onSaved) }}>Отозвать доступ</button>}
    <ActionFeedback action={action} /></div>
}
