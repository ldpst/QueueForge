import test from 'node:test'
import assert from 'node:assert/strict'
import { collectPages } from './collect-pages.js'

test('selector gathers every backend page and rejects a truncated response', async () => {
  const pages = [
    { items: [{ id: 1 }, { id: 2 }], total: 3 },
    { items: [{ id: 3 }], total: 3 },
  ]
  assert.deepEqual(await collectPages(index => pages[index]), [{ id: 1 }, { id: 2 }, { id: 3 }])
  await assert.rejects(collectPages(() => ({ items: [], total: 1 })), /Список изменился/)
})
