let csrfToken = null
let csrfPending = null

const statusMessages = {
  400: 'Проверьте введённые данные.',
  401: 'Сеанс завершён. Войдите снова.',
  403: 'Недостаточно прав или срок действия формы истёк. Обновите страницу.',
  404: 'Запрошенные данные не найдены.',
  409: 'Данные уже изменились. Обновите страницу и повторите действие.',
  429: 'Слишком много попыток. Подождите и повторите.',
  503: 'Сервис временно недоступен. Попробуйте позже.',
}

export class ApiError extends Error {
  constructor(status, fieldErrors = {}) {
    super(statusMessages[status] || (status ? 'Не удалось выполнить запрос.' : 'Нет связи с сервером. Проверьте подключение.'))
    this.status = status
    this.fieldErrors = fieldErrors
  }
}

export function clearCsrf() {
  csrfToken = null
  csrfPending = null
}

async function csrf() {
  if (!csrfPending) {
    csrfPending = fetch('/api/v1/auth/csrf', { credentials: 'same-origin' })
      .then(async response => {
        if (!response.ok) throw new ApiError(response.status)
        return response.json()
      })
      .then(data => { csrfToken = { headerName: data.headerName, token: data.token }; return csrfToken })
      .catch(error => { csrfPending = null; throw error })
  }
  return csrfPending
}

export async function api(path, { method = 'GET', body, signal, headers: extraHeaders = {} } = {}) {
  const headers = { ...extraHeaders }
  if (body !== undefined) headers['Content-Type'] = 'application/json'
  if (!['GET', 'HEAD'].includes(method)) {
    try {
      const token = csrfToken || await csrf()
      headers[token.headerName] = token.token
    } catch (error) {
      if (error instanceof ApiError) throw error
      throw new ApiError(0)
    }
  }
  let response
  try {
    response = await fetch(path, {
      method, headers, credentials: 'same-origin', signal,
      body: body === undefined ? undefined : JSON.stringify(body),
    })
  } catch (error) {
    if (error.name === 'AbortError') throw error
    throw new ApiError(0)
  }
  const contentType = response.headers.get('content-type') || ''
  const payload = contentType.includes('json') ? await response.json() : null
  if (!response.ok) {
    if (response.status === 401 || response.status === 403) clearCsrf()
    throw new ApiError(response.status, payload?.fieldErrors || {})
  }
  if (path === '/api/v1/auth/login' || path === '/api/v1/auth/logout' ||
      path === '/api/v1/auth/password/reset') clearCsrf()
  return payload
}
