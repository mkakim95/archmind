import { computed, onMounted, ref, watch, type Ref } from 'vue'
import { getService, listServices } from '@/api/catalog'
import type { CatalogService, ProjectionAvailability, VerifiedDiagram } from '@/api/types'
import { loadArchitectureFacts } from '@/composables/architectureFacts'
import { useI18n } from '@/i18n'
import { summarizeArchitecture } from '@/lib/architecture'
import { projectionAvailabilityMessageKey } from '@/lib/projectionAvailability'

/**
 * Loads the verified facts one service exposes for a single fact page. The page owns the
 * service, the catalog it is read against, and the facts themselves, so every section page
 * describes the same service the same way.
 */
export function useServiceArchitecture(serviceId: Ref<string>) {
  const { t } = useI18n()
  const service = ref<CatalogService | null>(null)
  const services = ref<CatalogService[]>([])
  const diagram = ref<VerifiedDiagram | null>(null)
  const projectionAvailability = ref<ProjectionAvailability | null>(null)
  const loading = ref(true)
  const error = ref('')
  const notice = ref('')
  const incomplete = ref(false)
  let generation = 0

  const inventory = computed(() =>
    summarizeArchitecture(diagram.value, serviceId.value, services.value),
  )
  /**
   * What an unavailable projection keeps from this page, or an empty string when it keeps
   * nothing. Only the pages that show cross-service facts have anything to report here.
   */
  const projectionMessage = computed(() => {
    const key = projectionAvailabilityMessageKey(projectionAvailability.value)
    return key ? t(key) : ''
  })

  async function load() {
    const requestedId = serviceId.value
    const current = ++generation
    loading.value = true
    error.value = ''
    notice.value = ''
    incomplete.value = false
    diagram.value = null
    projectionAvailability.value = null
    try {
      const [loadedService, catalog] = await Promise.all([getService(requestedId), listServices()])
      if (!isCurrent(current, requestedId)) return
      service.value = loadedService
      services.value = catalog
      if (!loadedService.active) {
        error.value = t('details.activateForArchitecture')
        return
      }
      const facts = await loadArchitectureFacts(loadedService, catalog)
      if (!isCurrent(current, requestedId)) return
      diagram.value = facts.diagram
      projectionAvailability.value = facts.projectionAvailability
      notice.value = facts.notice
      error.value = facts.error
      incomplete.value = facts.incomplete
    } catch (caught) {
      if (!isCurrent(current, requestedId)) return
      error.value =
        caught instanceof Error && caught.message ? caught.message : t('details.factsLoadError')
      incomplete.value = true
    } finally {
      if (isCurrent(current, requestedId)) loading.value = false
    }
  }

  function isCurrent(current: number, requestedId: string): boolean {
    return current === generation && requestedId === serviceId.value
  }

  onMounted(() => void load())
  watch(serviceId, () => void load())

  return {
    service,
    services,
    diagram,
    inventory,
    projectionAvailability,
    projectionMessage,
    loading,
    error,
    notice,
    incomplete,
    load,
  }
}
