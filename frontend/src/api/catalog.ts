import { requestJson } from './http'
import type { CatalogService, ServiceDraft } from './types'

const SERVICES_PATH = 'api/services'

export function listServices(): Promise<CatalogService[]> {
  return requestJson<CatalogService[]>(SERVICES_PATH)
}

export function getService(serviceId: string): Promise<CatalogService> {
  return requestJson<CatalogService>(servicePath(serviceId))
}

export function createService(draft: ServiceDraft): Promise<CatalogService> {
  return requestJson<CatalogService>(SERVICES_PATH, {
    method: 'POST',
    body: JSON.stringify(draft),
  })
}

export function updateService(serviceId: string, draft: ServiceDraft): Promise<CatalogService> {
  return requestJson<CatalogService>(servicePath(serviceId), {
    method: 'PUT',
    body: JSON.stringify(draft),
  })
}

export function deleteService(serviceId: string): Promise<void> {
  return requestJson<void>(servicePath(serviceId), {
    method: 'DELETE',
  })
}

export function changeServiceActivation(
  serviceId: string,
  active: boolean,
): Promise<CatalogService> {
  return requestJson<CatalogService>(`${servicePath(serviceId)}/activation`, {
    method: 'PATCH',
    body: JSON.stringify({ active }),
  })
}

function servicePath(serviceId: string): string {
  return `${SERVICES_PATH}/${encodeURIComponent(serviceId)}`
}
