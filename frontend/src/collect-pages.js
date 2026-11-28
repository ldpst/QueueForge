export async function collectPages(getPage) {
  const items = []
  for (let page = 0; ; page++) {
    const result = await getPage(page)
    items.push(...result.items)
    if (items.length >= result.total) return items
    if (!result.items.length) throw new Error('Список изменился при загрузке. Обновите страницу.')
  }
}
