import test from 'node:test'
import assert from 'node:assert/strict'
import { api, ApiError, clearCsrf } from './api.js'

const json = (body, status = 200) => new Response(JSON.stringify(body), {
  status, headers: { 'content-type': 'application/json' },
})

test('mutations use one CSRF token and login refreshes it', async () => {
  clearCsrf()
  const calls = []
  globalThis.fetch = async (path, options) => {
    calls.push({ path, options })
    if (path.endsWith('/csrf')) return json({ headerName: 'X-CSRF-TOKEN', token: `token-${calls.length}` })
    return json({ ok: true })
  }
  await api('/api/v1/auth/register', { method: 'POST', body: { email: 'x@example.test' } })
  await api('/api/v1/auth/register', { method: 'POST', body: { email: 'y@example.test' } })
  await api('/api/v1/auth/login', { method: 'POST', body: {} })
  await api('/api/v1/auth/logout', { method: 'POST' })
  assert.equal(calls.filter(call => call.path.endsWith('/csrf')).length, 2)
  assert.equal(calls[1].options.headers['X-CSRF-TOKEN'], 'token-1')
  assert.equal(calls[3].options.headers['X-CSRF-TOKEN'], 'token-1')
  assert.equal(calls[5].options.headers['X-CSRF-TOKEN'], 'token-5')
})

test('problem field errors and response codes reach UI without request data', async () => {
  clearCsrf()
  globalThis.fetch = async path => path.endsWith('/csrf')
    ? json({ headerName: 'X-CSRF-TOKEN', token: 'safe' })
    : json({ detail: 'duplicate', fieldErrors: { email: 'Already registered' } }, 409)
  await assert.rejects(api('/api/v1/auth/register', { method: 'POST', body: { password: 'hidden-secret' } }),
    error => error instanceof ApiError && error.status === 409 && error.fieldErrors.email === 'Already registered' &&
      !error.message.includes('hidden-secret'))
})

test('401, 429 and network errors stay distinct', async () => {
  clearCsrf()
  globalThis.fetch = async () => new Response(null, { status: 401 })
  await assert.rejects(api('/api/v1/auth/me'), error => error.status === 401 && error.message.includes('Войдите'))
  globalThis.fetch = async () => json({ detail: 'rate limited' }, 429)
  await assert.rejects(api('/api/v1/auth/me'), error => error.status === 429 && error.message.includes('Подождите'))
  globalThis.fetch = async () => { throw new TypeError('Failed to fetch') }
  await assert.rejects(api('/api/v1/auth/me'), error => error.status === 0 && error.message.includes('Нет связи'))
})

test('issuing forwards Idempotency-Key with CSRF and does not retry a lost response itself', async () => {
  clearCsrf()
  const calls = []
  globalThis.fetch = async (path, options) => {
    calls.push({ path, options })
    if (path.endsWith('/csrf')) return json({ headerName: 'X-CSRF-TOKEN', token: 'csrf' })
    throw new TypeError('connection lost')
  }
  await assert.rejects(api('/api/v1/tickets', {
    method: 'POST', body: { branchId: 'b', serviceId: 's' }, headers: { 'Idempotency-Key': 'same-key' },
  }), error => error.status === 0)
  assert.equal(calls.length, 2)
  assert.equal(calls[1].options.headers['Idempotency-Key'], 'same-key')
  assert.equal(calls[1].options.headers['X-CSRF-TOKEN'], 'csrf')
})
