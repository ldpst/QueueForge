const prefix = 'queueforge:issue:'

export function issueKey(storage, accountId, branchId, serviceId) {
  const name = `${prefix}${accountId}:${branchId}:${serviceId}`
  let key = storage.getItem(name)
  if (!key) {
    key = crypto.randomUUID()
    storage.setItem(name, key)
  }
  return key
}

export function clearIssueKey(storage, accountId, branchId, serviceId) {
  storage.removeItem(`${prefix}${accountId}:${branchId}:${serviceId}`)
}
