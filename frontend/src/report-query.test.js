import test from 'node:test'
import assert from 'node:assert/strict'
import { query, utcRange } from './report-query.js'

test('inclusive UTC dates become an exclusive backend range across leap day', () => {
  assert.deepEqual(utcRange('2024-02-29', '2024-03-01'), {
    from: '2024-02-29T00:00:00.000Z', to: '2024-03-02T00:00:00.000Z',
  })
  assert.equal(utcRange('2024-12-31', '2024-01-01'), null)
  assert.equal(utcRange('2026-02-30', '2026-03-01'), null)
  assert.equal(utcRange('2024-01-01', '2025-01-01'), null)
  assert.equal(utcRange('2024-01-01', '2025-01-01', Infinity)?.to, '2025-01-02T00:00:00.000Z')
})

test('optional report filters omit empty values and encode search input', () => {
  const params = new URLSearchParams(query({ from: '2026-11-01T00:00:00.000Z', branchId: '', q: 'A&B', page: 0 }))
  assert.equal(params.get('branchId'), null)
  assert.equal(params.get('q'), 'A&B')
  assert.equal(params.get('page'), '0')
})
