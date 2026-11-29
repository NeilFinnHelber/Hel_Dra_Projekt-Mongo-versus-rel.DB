import { computed, ref } from 'vue'
import { api, type BenchmarkResult, type WriteReport } from './api'

// gemeinsamer stand aller benchmark-läufe (query + write) für die karten und die laufzeiten-liste.
// ein poller für alle: solange irgendein lauf RUNNING ist, wird alle 2 s neu geladen.
// neue benchmark-art = weitere liste hier + eigener anzeige-block in RunHistory.vue

const POLL_MS = 2000

const queryRuns = ref<BenchmarkResult[]>([])
const writeRuns = ref<WriteReport[]>([])
const error = ref<string | null>(null)
let timer: number | undefined

const queryRunning = computed(() => queryRuns.value.some((r) => r.status === 'RUNNING'))
const writeRunning = computed(() => writeRuns.value.some((r) => r.status === 'RUNNING'))

async function refresh() {
  try {
    const [query, insert] = await Promise.all([
      api.results(),
      // write-endpoint gibt es nur im app-container; fehlt er, gibt es eben keine write-läufe
      api.writeReports().catch(() => [] as WriteReport[]),
    ])
    queryRuns.value = query
    writeRuns.value = insert
    error.value = null
  } catch (e) {
    error.value = String(e)
  }
  if (queryRunning.value || writeRunning.value) {
    if (timer === undefined) timer = window.setInterval(refresh, POLL_MS)
  } else {
    window.clearInterval(timer)
    timer = undefined
  }
}

export function useRuns() {
  return { queryRuns, writeRuns, queryRunning, writeRunning, error, refresh }
}
