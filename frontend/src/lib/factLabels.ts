import { t, type MessageKey } from '@/i18n'

const labels: Record<string, MessageKey> = {
  API_ENDPOINT: 'facts.endpoint',
  DATABASE_TABLE: 'facts.table',
  KAFKA_TOPIC: 'facts.topic',
  SERVICE: 'facts.service',
  READS_TABLE: 'architecture.accessRead',
  WRITES_TABLE: 'architecture.accessWrite',
  PRODUCES_EVENT: 'architecture.produces',
  CONSUMES_EVENT: 'architecture.consumes',
  EXPOSES_API: 'facts.exposes',
}

export function factLabel(value: string): string {
  const key = labels[value]
  return key ? t(key) : value
}
