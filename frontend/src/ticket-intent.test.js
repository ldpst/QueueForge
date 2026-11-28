import test from 'node:test'
import assert from 'node:assert/strict'
import { issueKey, clearIssueKey } from './ticket-intent.js'

test('one issuing intent keeps its key until the server confirms or user abandons it', () => {
  const values = new Map()
  const storage = {
    getItem: key => values.get(key) || null,
    setItem: (key, value) => values.set(key, value),
    removeItem: key => values.delete(key),
  }
  const first = issueKey(storage, 'user', 'branch', 'service')
  assert.match(first, /^[0-9a-f-]{36}$/)
  assert.equal(issueKey(storage, 'user', 'branch', 'service'), first)
  assert.notEqual(issueKey(storage, 'user', 'branch', 'other'), first)
  assert.notEqual(issueKey(storage, 'other-user', 'branch', 'service'), first)
  clearIssueKey(storage, 'user', 'branch', 'service')
  assert.notEqual(issueKey(storage, 'user', 'branch', 'service'), first)
})
