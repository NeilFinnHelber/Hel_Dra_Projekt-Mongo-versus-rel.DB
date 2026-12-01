import { computed, ref } from 'vue'
import { api, type BenchmarkResult, type K6Status, type WriteReport } from './api'

// gemeinsamer stand aller benchmark-läufe (query + write) für die karten und die laufzeiten-liste.
// ein poller für alle: solange irgendein lauf RUNNING ist, wird alle 2 s neu geladen.
// write-läufe startet k6 von außen -> zusätzlich alle 10 s nachsehen, ob ein neuer dazugekommen ist.
// neue benchmark-art = weitere liste hier + eigener anzeige-block in RunHistory.vue

const POLL_MS = 2000
const IDLE_POLL_MS = 10000

const queryRuns = ref<BenchmarkResult[]>([])
const writeRuns = ref<WriteReport[]>([])
/** vom backend gestarteter k6 prozess, null = endpoint nicht da (backend nicht im container) */
const k6 = ref<K6Status | null>(null)
const error = ref<string | null>(null)
let timer: number | undefined
let timerInterval: number | undefined

const queryRunning = computed(() => queryRuns.value.some((r) => r.status === 'RUNNING'))
// k6 läuft schon, bevor er seinen lauf anmeldet -> beides zählt
const writeRunning = computed(
  () => writeRuns.value.some((r) => r.status === 'RUNNING') || k6.value?.running === true,
)

async function refresh() {
  try {
    const [query, insert, k6Status] = await Promise.all([
      api.results(),
      // write-endpoint gibt es nur im app-container; fehlt er, gibt es eben keine write-läufe
      api.writeReports().catch(() => [] as WriteReport[]),
      api.k6Status().catch(() => null),
    ])
    queryRuns.value = query
    writeRuns.value = insert
    k6.value = k6Status
    error.value = null
  } catch (e) {
    error.value = String(e)
  }
  const interval = queryRunning.value || writeRunning.value ? POLL_MS : IDLE_POLL_MS
  if (interval !== timerInterval) {
    window.clearInterval(timer)
    timer = window.setInterval(refresh, interval)
    timerInterval = interval
  }
}

export function useRuns() {
  return { queryRuns, writeRuns, k6, queryRunning, writeRunning, error, refresh }
}
