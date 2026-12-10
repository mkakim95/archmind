import type { InjectionKey } from 'vue'
import type { CatalogService, IndexingJob, ServiceGroup } from '@/api/types'

/**
 * Wiring the catalog listing hands to every level of the group tree. Passing it
 * through provide/inject keeps the recursive group node free of a long chain of
 * re-emitted events.
 */
export interface ServiceTreeContext {
  isGroupExpanded: (groupId: string) => boolean
  toggleGroup: (groupId: string) => void
  isServiceExpanded: (serviceId: string) => boolean
  toggleService: (serviceId: string) => void
  busyServiceId: () => string
  /** The run currently indexing this service, so a card can show its progress. */
  activeJob: (serviceId: string) => IndexingJob | null
  addSubgroup: (parent: ServiceGroup) => void
  editGroup: (group: ServiceGroup) => void
  deleteGroup: (group: ServiceGroup) => void
  editService: (service: CatalogService) => void
  activateService: (service: CatalogService) => void
  reindexService: (service: CatalogService) => void
  showFailure: (service: CatalogService) => void
}

export const serviceTreeKey: InjectionKey<ServiceTreeContext> = Symbol('serviceTree')
