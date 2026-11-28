import { useState } from 'react'
import { Link, useLocation, useNavigate, useSearchParams } from 'react-router'
import { api } from './api.js'

const fieldHints = {
  email: 'Укажите корректный адрес электронной почты.',
  password: 'Пароль должен содержать от 12 до 72 символов.',
  displayName: 'Укажите имя.',
  token: 'Проверьте код и попробуйте снова.',
}

function AuthFrame({ title, intro, children, foot }) {
  return <div className="auth-shell"><div className="auth-card">
    <h1>{title}</h1>{intro && <p className="form-help">{intro}</p>}
    {children}<div className="auth-foot">{foot}</div>
  </div><aside className="auth-aside"><h2>В вашем аккаунте</h2><ul><li>Активные талоны и история посещений</li><li>Статус очереди и номер окна</li><li>Уведомления по почте и в Telegram</li></ul><Link to="/">Посмотреть организации ↗</Link></aside></div>
}

function Field({ name, label, type = 'text', autoComplete, value, onChange, error, minLength, maxLength, inputMode, pattern }) {
  return <label className="field"><span>{label}</span>
    <input name={name} type={type} autoComplete={autoComplete} value={value} onChange={event => onChange(event.target.value)}
      aria-invalid={Boolean(error)} aria-describedby={error ? `${name}-error` : undefined} required minLength={minLength} maxLength={maxLength} inputMode={inputMode} pattern={pattern} />
    {error && <small className="field-error" id={`${name}-error`}>{error === 'Already registered' ? 'Этот адрес уже зарегистрирован.' : fieldHints[name] || error}</small>}
  </label>
}

function useForm(initial) {
  const [values, setValues] = useState(initial)
  const [error, setError] = useState(null)
  const [busy, setBusy] = useState(false)
  function field(name) {
    return { value: values[name], onChange: value => setValues(current => ({ ...current, [name]: value })), error: error?.fieldErrors?.[name] }
  }
  async function submit(event, action) {
    event.preventDefault()
    setError(null)
    setBusy(true)
    try { await action(values) } catch (failure) { setError(failure) } finally { setBusy(false) }
  }
  return { values, field, submit, error, busy }
}

function ErrorNote({ error, login = false }) {
  return error && <p className="form-error" role="alert">{login && error.status === 401 ? 'Неверный адрес или пароль.' : error.message}</p>
}

export function Login({ onLogin }) {
  const form = useForm({ email: '', password: '' })
  const navigate = useNavigate()
  const location = useLocation()
  return <AuthFrame title="Войти в QueueForge"
    foot={<><Link to="/password/forgot">Забыли пароль?</Link><span>Нет аккаунта? <Link to="/register">Зарегистрироваться</Link></span></>}>
    <form onSubmit={event => form.submit(event, async values => {
      const account = await api('/api/v1/auth/login', { method: 'POST', body: values })
      onLogin(account)
      navigate(location.state?.from || '/', { replace: true })
    })}>
      <Field name="email" label="Электронная почта" type="email" autoComplete="email" maxLength={320} {...form.field('email')} />
      <Field name="password" label="Пароль" type="password" autoComplete="current-password" {...form.field('password')} />
      <ErrorNote error={form.error} login /><button className="button primary full" disabled={form.busy}>{form.busy ? 'Входим…' : 'Войти'}</button>
    </form>
  </AuthFrame>
}

export function Register() {
  const form = useForm({ displayName: '', email: '', password: '' })
  const [done, setDone] = useState(false)
  return <AuthFrame title="Регистрация"
    foot={<span>Уже есть аккаунт? <Link to="/login">Войти</Link></span>}>
    {done ? <div className="success-box" role="status"><strong>Аккаунт создан.</strong>
      <p>Проверьте почту для подтверждения адреса. После входа можно запросить код повторно.</p>
      <div className="success-actions"><Link className="button primary" to="/email/confirm" state={{ email: form.values.email }}>Ввести код</Link>
        <Link className="button secondary" to="/login">Войти</Link></div></div> :
      <form onSubmit={event => form.submit(event, async values => {
        await api('/api/v1/auth/register', { method: 'POST', body: values }); setDone(true)
      })}>
        <Field name="displayName" label="Имя" autoComplete="name" maxLength={255} {...form.field('displayName')} />
        <Field name="email" label="Электронная почта" type="email" autoComplete="email" maxLength={320} {...form.field('email')} />
        <Field name="password" label="Пароль (от 12 символов)" type="password" autoComplete="new-password" minLength={12} maxLength={72} {...form.field('password')} />
        <ErrorNote error={form.error} /><button className="button primary full" disabled={form.busy}>{form.busy ? 'Создаём…' : 'Создать аккаунт'}</button>
      </form>}
  </AuthFrame>
}

export function ForgotPassword() {
  const form = useForm({ email: '' })
  const [done, setDone] = useState(false)
  return <AuthFrame title="Забыли пароль?" intro="Отправим код сброса, если адрес зарегистрирован."
    foot={<Link to="/login">Вернуться ко входу</Link>}>
    {done ? <div className="success-box" role="status"><p>Если аккаунт с таким адресом существует, письмо с кодом отправлено.</p>
      <Link className="button primary" to="/password/reset">Ввести код сброса</Link></div> :
      <form onSubmit={event => form.submit(event, async values => {
        await api('/api/v1/auth/password/forgot', { method: 'POST', body: values }); setDone(true)
      })}>
        <Field name="email" label="Электронная почта" type="email" autoComplete="email" maxLength={320} {...form.field('email')} />
        <ErrorNote error={form.error} /><button className="button primary full" disabled={form.busy}>Отправить код</button>
      </form>}
  </AuthFrame>
}

export function ResetPassword() {
  const [params] = useSearchParams()
  const form = useForm({ token: params.get('token') || '', password: '' })
  const [done, setDone] = useState(false)
  return <AuthFrame title="Новый пароль" intro="Введите код из письма и новый пароль."
    foot={<Link to="/login">Вернуться ко входу</Link>}>
    {done ? <div className="success-box" role="status"><strong>Пароль обновлён.</strong><p>Войдите с новым паролем.</p>
      <Link className="button primary" to="/login">Войти</Link></div> :
      <form onSubmit={event => form.submit(event, async values => {
        await api('/api/v1/auth/password/reset', { method: 'POST', body: values }); setDone(true)
      })}>
        <Field name="token" label="Код сброса" autoComplete="one-time-code" maxLength={256} {...form.field('token')} />
        <Field name="password" label="Новый пароль (от 12 символов)" type="password" autoComplete="new-password" minLength={12} maxLength={72} {...form.field('password')} />
        <ErrorNote error={form.error} /><button className="button primary full" disabled={form.busy}>Сохранить пароль</button>
      </form>}
  </AuthFrame>
}

export function ConfirmEmail({ account, refreshAccount }) {
  const location = useLocation()
  const form = useForm({ email: location.state?.email || '', token: '' })
  const [done, setDone] = useState(false)
  const [notice, setNotice] = useState('')
  const [requestError, setRequestError] = useState(null)
  return <AuthFrame title="Подтвердите почту" intro="Введите шестизначный код из письма. Код действует 10 минут."
    foot={<Link to="/">На главную</Link>}>
    {done ? <div className="success-box" role="status"><strong>Адрес подтверждён.</strong><p>Теперь доступны действия, требующие подтвержденной почты.</p></div> :
      <form onSubmit={event => form.submit(event, async values => {
        await api('/api/v1/auth/email/confirm', { method: 'POST', body: { ...values, email: account?.email || values.email } })
        setDone(true)
        if (account) await refreshAccount()
      })}>
        {account ? <p>{account.email}</p> : <Field name="email" label="Электронная почта" type="email" autoComplete="email" maxLength={320} {...form.field('email')} />}
        <Field name="token" label="Код подтверждения (6 цифр)" autoComplete="one-time-code" inputMode="numeric" pattern="[0-9]{6}" minLength={6} maxLength={6} {...form.field('token')} />
        <ErrorNote error={form.error} /><button className="button primary full" disabled={form.busy}>Подтвердить</button>
      </form>}
    {account && !done && <div className="request-again"><p>Письмо не пришло?</p>
      <button className="text-button" onClick={async () => {
        setNotice(''); setRequestError(null)
        try { await api('/api/v1/auth/email/confirmation/request', { method: 'POST' }); setNotice('Новый код отправлен, если почтовый сервис доступен.') }
        catch (error) { setRequestError(error) }
      }}>Отправить код ещё раз</button>
      {notice && <p role="status">{notice}</p>}<ErrorNote error={requestError} />
    </div>}
  </AuthFrame>
}
