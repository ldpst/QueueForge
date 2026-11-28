export function utcRange(first, last, maxDays = 366) {
  const from = Date.parse(`${first}T00:00:00.000Z`)
  const lastDay = Date.parse(`${last}T00:00:00.000Z`)
  const days = (lastDay - from) / 86400000 + 1
  if (!Number.isInteger(days) || days < 1 || days > maxDays ||
      new Date(from).toISOString().slice(0, 10) !== first ||
      new Date(lastDay).toISOString().slice(0, 10) !== last) return null
  return { from: new Date(from).toISOString(), to: new Date(lastDay + 86400000).toISOString() }
}

export function query(values) {
  const params = new URLSearchParams()
  for (const [key, value] of Object.entries(values)) {
    if (value !== '' && value != null) params.set(key, String(value))
  }
  return params.toString()
}
