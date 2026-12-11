<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { searchFacts, type IndexedFact } from '@/api/facts'
import { useI18n } from '@/i18n'
import { factLabel } from '@/lib/factLabels'
import { isSafeHttpUrl } from '@/lib/format'

const route = useRoute()
const router = useRouter()
const { t } = useI18n()
const dialog = ref<HTMLDialogElement>()
const input = ref<HTMLInputElement>()
const query = ref('')
const opened = ref(false)
const items = ref<IndexedFact[]>([])
const offset = ref(0)
const busy = ref(false)
const failed = ref(false)
const more = ref(false)
const retry = ref(0)
const shortcut = /Mac|iPhone|iPad/.test(navigator.platform) ? '⌘ K' : 'Ctrl K'

function open() {
  if (!dialog.value?.open) dialog.value?.showModal()
  opened.value = true
  input.value?.focus()
}

function close() {
  dialog.value?.close()
}

function reset() {
  opened.value = false
  query.value = ''
  offset.value = 0
}

function shortcutPressed(event: KeyboardEvent) {
  if ((event.metaKey || event.ctrlKey) && !event.altKey && !event.shiftKey && event.key.toLowerCase() === 'k') {
    event.preventDefault()
    open()
  }
}

onMounted(() => window.addEventListener('keydown', shortcutPressed))
onBeforeUnmount(() => window.removeEventListener('keydown', shortcutPressed))
watch(() => route.fullPath, close)
watch(query, () => { offset.value = 0 }, { flush: 'sync' })
watch([opened, query, offset, retry], ([visible, raw, start], _, onCleanup) => {
  items.value = []
  more.value = false
  failed.value = false
  const term = raw.trim()
  busy.value = visible && !!term
  if (!busy.value) return

  const controller = new AbortController()
  const timer = window.setTimeout(async () => {
    try {
      const page = await searchFacts(term, start, controller.signal)
      if (!controller.signal.aborted) {
        items.value = page.items
        more.value = page.hasMore
      }
    } catch {
      if (!controller.signal.aborted) failed.value = true
    } finally {
      if (!controller.signal.aborted) busy.value = false
    }
  }, 150)
  onCleanup(() => { window.clearTimeout(timer); controller.abort() })
})

function card(fact: IndexedFact) {
  return fact.kind === 'SERVICE' ? `/services/${fact.serviceId}` : `/facts/${fact.id}`
}

function openFirst() {
  if (items.value[0]) {
    void router.push(card(items.value[0]))
    close()
  }
}

function step(event: KeyboardEvent, direction: number) {
  const links = Array.from(dialog.value?.querySelectorAll<HTMLAnchorElement>('.fact-hit') ?? [])
  if (!links.length) return
  event.preventDefault()
  const current = links.indexOf(document.activeElement as HTMLAnchorElement)
  if (direction < 0 && current <= 0) input.value?.focus()
  else links[Math.min(links.length - 1, current + direction)]?.focus()
}
</script>

<template>
  <button class="button button--ghost fact-search-trigger" type="button" aria-haspopup="dialog"
    :aria-label="t('facts.title')" aria-keyshortcuts="Meta+K Control+K" @click="open">
    <svg viewBox="0 0 24 24" width="16" height="16" fill="none" stroke="currentColor" stroke-width="2" aria-hidden="true">
      <circle cx="10" cy="10" r="6.5" /><path d="m15 15 6 6" />
    </svg>
    <span>{{ t('facts.search') }}</span><kbd>{{ shortcut }}</kbd>
  </button>
  <dialog ref="dialog" class="fact-search" aria-labelledby="fact-search-title" @close="reset" @keydown.esc.stop.prevent="close"
    @keydown.down="step($event, 1)" @keydown.up="step($event, -1)">
    <header class="fact-search__head">
      <h2 id="fact-search-title">{{ t('facts.title') }}</h2>
      <button type="button" class="icon-button" :aria-label="t('facts.close')" @click="close">×</button>
    </header>
    <input ref="input" v-model="query" type="search" maxlength="256" autocomplete="off"
      :aria-label="t('facts.title')" :placeholder="t('facts.prompt')" @keydown.enter.prevent="openFirst">
    <p v-if="!query.trim()" class="fact-search__status">{{ t('facts.hint') }}</p>
    <p v-else-if="busy" role="status">{{ t('facts.loading') }}</p>
    <p v-else-if="failed" role="alert">{{ t('facts.error') }}
      <button type="button" @click="retry++">{{ t('common.tryAgain') }}</button>
    </p>
    <p v-else-if="!items.length" role="status">{{ t('facts.empty') }}</p>
    <ul v-else class="fact-search__hits">
      <li v-for="fact in items" :key="fact.id">
        <RouterLink :to="card(fact)" class="fact-hit" @click="close">
          <small>{{ factLabel(fact.kind) }}<template v-if="fact.kind !== 'SERVICE'"> · {{ fact.serviceName }}</template></small>
          <strong>{{ fact.name }}</strong>
          <span v-if="fact.usages.length">{{ fact.usages.map(u => factLabel(u.role)).join(' · ') }}</span>
        </RouterLink>
        <a v-if="fact.source.url && isSafeHttpUrl(fact.source.url)" :href="fact.source.url"
          target="_blank" rel="noopener noreferrer" :aria-label="t('facts.sourceFor', {name: fact.name})">
          {{ t('facts.source') }} ↗
        </a>
      </li>
    </ul>
    <footer v-if="more || offset" class="fact-search__pages">
      <button v-if="offset" class="button button--ghost" @click="offset = 0">{{ t('facts.first') }}</button>
      <button v-if="more" class="button button--ghost" @click="offset += items.length">{{ t('facts.next') }}</button>
    </footer>
  </dialog>
</template>

<style scoped>
.fact-search-trigger { gap: .5rem; min-height: 2.1rem; padding: .35rem .7rem; border: 1px solid var(--line-frame); background: var(--panel); color: var(--text); white-space: nowrap; }
.fact-search-trigger:not(:disabled):hover { border-color: var(--ink); background: var(--ink); color: var(--ink-inv); }
.fact-search-trigger:not(:disabled):hover kbd { border-color: color-mix(in srgb, var(--ink-inv) 40%, transparent); color: var(--ink-inv); background: transparent; }
kbd { display: inline-flex; align-items: center; padding: .12rem .36rem; border: 1px solid var(--line); border-radius: 3px; font: .68rem var(--font-mono); color: var(--text-muted); background: var(--panel-soft); white-space: nowrap; line-height: 1.1; }
.fact-search { position: fixed; inset: min(12vh, 6rem) 0 auto 0; box-sizing: border-box; width: min(38rem, calc(100% - 2rem)); max-height: 76vh;
  margin: 0 auto; padding: 1.25rem; border: 1.5px solid var(--line-frame);
  border-radius: var(--radius); color: var(--text); background: var(--panel); box-shadow: 8px 8px 0 var(--editorial-shadow-strong), var(--shadow-lg); }
.fact-search::backdrop { background: var(--overlay); }
.fact-search__head, .fact-search__pages, .fact-search__hits li { display: flex; align-items: center; justify-content: space-between; gap: .75rem; }
.fact-search h2 { font-family: var(--font-serif); font-size: 1.38rem; font-weight: 500; margin: 0; }
.fact-search input { width: 100%; margin-top: .75rem; padding: .72rem .8rem; font: inherit; border: 1.5px solid var(--line-frame);
  color: var(--text); background: var(--bg-raised); border-radius: var(--radius-sm); }
.fact-search input::-webkit-search-cancel-button { -webkit-appearance: none; appearance: none; }
.fact-search input:focus { outline: none; border-color: var(--accent); box-shadow: 0 0 0 2px var(--accent-soft); }
.fact-search p, .fact-hit small, .fact-hit span { font-size: .83rem; color: var(--text-muted); }
.fact-hit small { font-family: var(--font-mono); font-size: .71rem; letter-spacing: .04em; text-transform: uppercase; }
.fact-search__hits { list-style: none; margin: .8rem 0 0; padding: 0; }
.fact-search__hits li { border-top: 1px solid var(--line); }
.fact-search__hits li > a:last-child:not(.fact-hit) { flex-shrink: 0; font-family: var(--font-mono); font-size: .75rem; color: var(--accent); text-decoration: none; }
.fact-search__hits li > a:last-child:not(.fact-hit):hover { text-decoration: underline; }
.fact-hit { display: grid; gap: .18rem; flex: 1; min-width: 0; padding: .7rem .45rem; border-radius: var(--radius-sm); text-decoration: none; color: var(--text); overflow-wrap: anywhere; transition: background var(--transition), transform var(--transition); }
.fact-hit:hover, .fact-hit:focus-visible { background: var(--accent-soft); transform: translateX(3px); }
.fact-search__pages { justify-content: flex-end; margin-top: .5rem; }
@media (max-width: 480px) { .fact-search-trigger span { display: none; } }
@media (max-width: 700px) { .fact-search-trigger kbd { display: none; } }
</style>
