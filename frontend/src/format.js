export function localDate(date, timezone) {
  if (!date) return 'Нет данных'
  try {
    return new Intl.DateTimeFormat('ru-RU', {
      dateStyle: 'medium', timeStyle: 'short', timeZone: timezone || 'UTC',
    }).format(new Date(date))
  } catch {
    return 'Нет данных'
  }
}

export function estimateText(queue) {
  if (queue?.estimatedWaitMinutes != null) return `Около ${queue.estimatedWaitMinutes} мин`
  return queue?.estimateUnavailableReason === 'NO_OPEN_WINDOW'
    ? 'Нет открытых окон'
    : queue?.estimateUnavailableReason === 'QUEUE_INACTIVE'
      ? 'Очередь сейчас недоступна'
    : 'Пока нет данных для оценки'
}
