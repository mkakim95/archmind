import { requestJson } from './http'
import type { ServiceGroup, ServiceGroupDraft } from './types'

const GROUPS_PATH = 'api/service-groups'

export function listServiceGroups(): Promise<ServiceGroup[]> {
  return requestJson<ServiceGroup[]>(GROUPS_PATH)
}

export function createServiceGroup(draft: ServiceGroupDraft): Promise<ServiceGroup> {
  return requestJson<ServiceGroup>(GROUPS_PATH, {
    method: 'POST',
    body: JSON.stringify(draft),
  })
}

export function updateServiceGroup(
  groupId: string,
  draft: ServiceGroupDraft,
): Promise<ServiceGroup> {
  return requestJson<ServiceGroup>(groupPath(groupId), {
    method: 'PUT',
    body: JSON.stringify(draft),
  })
}

export function deleteServiceGroup(groupId: string): Promise<void> {
  return requestJson<void>(groupPath(groupId), { method: 'DELETE' })
}

function groupPath(groupId: string): string {
  return `${GROUPS_PATH}/${encodeURIComponent(groupId)}`
}
