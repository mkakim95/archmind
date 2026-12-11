import { t } from '@/i18n'
import { factLabel } from './factLabels'
import { projectionAvailabilityMessageKey } from './projectionAvailability'

export function impactReason(reason: string | null | undefined) {
  if (!reason || reason === 'NO_SUPPORTED_INTERACTION') return t('impact.unresolved')
  if (reason === 'UNSUPPORTED') return t('impact.unsupported')
  const key = projectionAvailabilityMessageKey(reason)
  return key ? t(key) : reason
}

export function impactRole(role: string) {
  return role === 'CALLS_HTTP' ? t('impact.calls') : factLabel(role)
}

export function impactRoles(roles: string[]) {
  if (roles.length === 2 && roles.includes('READS_TABLE') && roles.includes('WRITES_TABLE')) {
    return t('architecture.accessReadWrite')
  }
  return roles.map(impactRole).join(' · ')
}

export function resourceKind(kind: string) {
  if (kind === 'EVENT_CHANNEL') return t('facts.topic')
  if (kind === 'DATA_RESOURCE') return t('facts.table')
  return factLabel(kind)
}
