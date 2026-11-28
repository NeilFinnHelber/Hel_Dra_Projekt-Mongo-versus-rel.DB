import { computed, ref } from 'vue'
import { api, type BenchmarkResult, type InsertReport } from './api'

// gemeinsamer stand aller benchmark-läufe (query + insert) für die karten und die laufzeiten-liste.
// ein poller für alle: solange irgendein lauf RUNNING ist, wird alle 2 s neu geladen.
// neue benchmark-art = weitere liste hier + eigener anzeige-block in RunHistory.vue

const POLL_MS = 2000

const queryRuns = ref<BenchmarkResult[]>([])
const insertRuns = ref<InsertReport[]>([])
const error = ref<string | null>(null)
let timer: number | undefined

const queryRunning = computed(() => queryRuns.value.some((r) => r.status === 'RUNNING'))
const insertRunning = computed(() => insertRuns.value.some((r) => r.status === 'RUNNING'))

async function refresh() {
  try {
    const [query, insert] = await Promise.all([
      api.results(),
      // insert-endpoint gibt es nur im app-container; fehlt er, gibt es eben keine insert-läufe
      api.insertReports().catch(() => [] as InsertReport[]),
    ])
    queryRuns.value = query
    insertRuns.value = insert
    error.value = null
  } catch (e) {
    error.value = String(e)
  }
  if (queryRunning.value || insertRunning.value) {
    if (timer === undefined) timer = window.setInterval(refresh, POLL_MS)
  } else {
    window.clearInterval(timer)
    timer = undefined
  }
}

export function useRuns() {
  return { queryRuns, insertRuns, queryRunning, insertRunning, error, refresh }
}
