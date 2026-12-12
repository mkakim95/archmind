<script setup lang="ts">
import { inject, ref } from 'vue'
import ServiceCard from '@/components/ServiceCard.vue'
import { serviceTreeKey } from '@/components/serviceTree'
import type { GroupNode } from '@/lib/groups'
import { useI18n } from '@/i18n'

defineProps<{ node: GroupNode }>()

const { t } = useI18n()
const tree = inject(serviceTreeKey)

if (!tree) throw new Error('ServiceGroupNode requires a service tree context')

const actions = ref<HTMLDetailsElement | null>(null)

function closeActions() {
  if (actions.value) actions.value.open = false
}

function handleActionsBlur(event: FocusEvent) {
  if (!actions.value?.contains(event.relatedTarget as Node | null)) closeActions()
}

function dismissActions() {
  actions.value?.querySelector('summary')?.focus()
  closeActions()
}
</script>

<template>
  <section
    class="group-node"
    :class="{ 'group-node--open': tree!.isGroupExpanded(node.group.id) }"
  >
    <div class="group-node__header">
      <h2 class="group-node__heading">
        <button
          class="group-node__toggle"
          type="button"
          :aria-expanded="tree!.isGroupExpanded(node.group.id)"
          :aria-controls="`group-body-${node.group.id}`"
          :title="
            tree!.isGroupExpanded(node.group.id)
              ? t('groups.collapse')
              : t('groups.expand')
          "
          @click="tree!.toggleGroup(node.group.id)"
        >
          <span class="service-card__chevron" aria-hidden="true"></span>
          <svg class="group-folder" viewBox="0 0 24 24" aria-hidden="true">
            <path d="M2 6a2 2 0 0 1 2-2h6l3 3h7a2 2 0 0 1 2 2v9a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2z" />
          </svg>
          <span class="group-node__identity">
            <span class="group-node__name" :title="node.group.name">{{ node.group.name }}</span>
            <span v-if="node.group.path.toLowerCase() !== node.group.name.toLowerCase()" class="group-node__path" :title="node.group.path">{{ node.group.path }}</span>
          </span>
        </button>
      </h2>
      <span class="group-node__counts">
        <span v-if="node.children.length" class="count-pill" :title="t('groups.subgroupCount')">
          {{ t(node.children.length === 1 ? 'groups.oneSubgroup' : 'groups.subgroups', { count: node.children.length }) }}
        </span>
        <span class="count-pill" :title="t('groups.serviceCount')">
          {{ t(node.totalServices === 1 ? 'groups.oneService' : 'groups.services', { count: node.totalServices }) }}
        </span>
      </span>
      <details ref="actions" class="group-node__actions" name="catalog-group-actions"
        @keydown.esc.stop="dismissActions" @focusout="handleActionsBlur">
        <summary :aria-label="t('groups.actions', { name: node.group.name })"
          :title="t('groups.actions', { name: node.group.name })">⋯</summary>
        <div class="group-actions-list" @click="dismissActions">
          <button class="text-button" type="button" @click="tree!.addSubgroup(node.group)">
            {{ t('groups.addSubgroup') }}
          </button>
          <button class="text-button" type="button" @click="tree!.editGroup(node.group)">
            {{ t('groups.rename') }}
          </button>
          <button class="text-button text-button--danger" type="button" @click="tree!.deleteGroup(node.group)">
            {{ t('groups.delete') }}
          </button>
        </div>
      </details>
    </div>

    <div
      v-show="tree!.isGroupExpanded(node.group.id)"
      :id="`group-body-${node.group.id}`"
      class="group-node__body"
    >
      <ServiceGroupNode v-for="child in node.children" :key="child.group.id" :node="child" />
      <ServiceCard
        v-for="service in node.services"
        :key="service.id"
        :service="service"
        :job="tree!.activeJob(service.id)"
        :expanded="tree!.isServiceExpanded(service.id)"
        :busy="tree!.busyServiceId() === service.id"
        :locked="Boolean(tree!.busyServiceId())"
        @toggle="tree!.toggleService(service.id)"
        @edit="tree!.editService(service)"
        @activate="tree!.activateService(service)"
        @reindex="tree!.reindexService(service)"
        @failure="tree!.showFailure(service)"
      />
      <p v-if="!node.children.length && !node.services.length" class="group-node__empty">
        {{ t('groups.empty') }}
      </p>
    </div>
  </section>
</template>
