<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref } from 'vue'
import { api, type Database, type InsertReport, type InsertSummary } from '../api'

// insert benchmark (#8) über /tests/insert: kompletter datensatz in eine leere db,
// warmups + wiederholungen, statistik. gemessen wird im backend, hier nur steuern + anzeigen.

const DATABASES: Database[] = ['rel', 'mongo', 'mongo-ref']
const SCALES = [100, 1000, 10000, 100000]
const POLL_MS = 2000
const STORAGE_KEY = 'insertBenchmarkId'

const available = ref<boolean | null>(null)
const databases = ref<Database[]>([...DATABASES])
const scales = ref<number[]>([100, 1000])
const repetitions = ref(5)
const warmups = ref(1)

const report = ref<InsertReport | null>(null)
const error = ref<string | null>(null)
const starting = ref(false)
let timer: number | undefined

const running = computed(() => report.value?.status === 'RUNNING')

/** zeilen nach skalierung gruppiert, schnellster mittelwert pro skalierung markiert */
const rows = computed(() => {
  const list = [...(report.value?.summaries ?? [])].sort(
    (a, b) => a.scale - b.scale || DATABASES.indexOf(a.database) - DATABASES.indexOf(b.database),
  )
  const fastest = new Map<number, number>()
  for (const s of list) {
    fastest.set(s.scale, Math.min(fastest.get(s.scale) ?? Infinity, s.meanMs))
  }
  return list.map((s) => ({ ...s, fastest: list.filter((x) => x.scale === s.scale).length > 1 && s.meanMs === fastest.get(s.scale) }))
})

function fmt(ms: number) {
  return ms.toLocaleString('de-AT', { minimumFractionDigits: 1, maximumFractionDigits: 1 })
}

function rate(s: InsertSummary) {
  return Math.round(s.recordsPerSecond).toLocaleString('de-AT')
}

async function refresh(id: number) {
  try {
    report.value = await api.insertReport(id)
    error.value = null
  } catch (e) {
    // z. b. backend neu gestartet -> report weg (nur im speicher)
    report.value = null
    remember(null)
    error.value = String(e).includes('HTTP 404') ? null : String(e)
  }
  if (!running.value) {
    window.clearInterval(timer)
    timer = undefined
  }
}

function poll(id: number) {
  window.clearInterval(timer)
  timer = window.setInterval(() => refresh(id), POLL_MS)
}

/** letzte lauf-id merken, damit ein reload den laufenden benchmark wieder anzeigt */
function remember(id: number | null) {
  try {
    if (id === null) localStorage.removeItem(STORAGE_KEY)
    else localStorage.setItem(STORAGE_KEY, String(id))
  } catch {
    // storage nicht verfügbar -> nur kein wiederherstellen nach reload
  }
}

async function start() {
  if (databases.value.length === 0 || scales.value.length === 0) {
    error.value = 'Mindestens eine Datenbank und eine Skalierung wählen.'
    return
  }
  const total = databases.value.length * scales.value.length * (warmups.value + repetitions.value)
  if (!confirm(`${total} Messungen starten? Die gewählten Datenbanken werden geleert.`)) {
    return
  }
  starting.value = true
  try {
    report.value = await api.startInsert({
      databases: databases.value,
      scales: [...scales.value].sort((a, b) => a - b),
      repetitions: repetitions.value,
      warmups: warmups.value,
    })
    error.value = null
    remember(report.value.id)
    poll(report.value.id)
  } catch (e) {
    error.value = String(e)
  } finally {
    starting.value = false
  }
}

onMounted(async () => {
  available.value = await api.insertAvailable().catch(() => false)
  let last: string | null = null
  try {
    last = localStorage.getItem(STORAGE_KEY)
  } catch {
    last = null
  }
  if (available.value && last) {
    await refresh(Number(last))
    if (running.value) poll(Number(last))
  }
})
onUnmounted(() => window.clearInterval(timer))
</script>

<template>
  <section class="card">
    <h2>Insert-Benchmark</h2>
    <p class="hint">Fügt den Testdatensatz mehrmals in eine leere Datenbank ein und wertet die Zeiten aus.</p>

    <p v-if="available === false" class="error">
      Nicht verfügbar – Backend mit <code>docker compose up -d</code> starten.
    </p>

    <form v-if="available" class="controls" @submit.prevent="start">
      <fieldset class="chips">
        <legend>Datenbanken</legend>
        <label v-for="db in DATABASES" :key="db"><input v-model="databases" type="checkbox" :value="db" /> {{ db }}</label>
      </fieldset>
      <fieldset class="chips">
        <legend>Skalierung</legend>
        <label v-for="s in SCALES" :key="s">
          <input v-model="scales" type="checkbox" :value="s" /> {{ s.toLocaleString('de-AT') }}
        </label>
      </fieldset>
      <fieldset class="stack">
        <legend>Läufe</legend>
        <label>Wiederholungen <input v-model.number="repetitions" type="number" min="1" max="20" /></label>
        <label>Aufwärmläufe <input v-model.number="warmups" type="number" min="0" max="3" /></label>
      </fieldset>
      <button type="submit" :disabled="starting || running">
        {{ running ? 'Läuft …' : starting ? 'Startet …' : 'Insert-Benchmark starten' }}
      </button>
    </form>
    <p v-if="error" class="error">{{ error }}</p>

    <article v-if="report" class="result">
      <header>
        <strong>Lauf {{ report.id }}</strong>
        <span class="result-title">{{ report.config.databases.join(', ') }}</span>
        <span>{{ report.config.repetitions }} Wiederholungen</span>
        <span :class="['status', report.status.toLowerCase()]">{{ report.status }}</span>
        <span v-if="running" class="hint running-hint">{{ report.completedSteps }} / {{ report.totalSteps }} Messungen</span>
        <span v-else class="downloads">
          <a :href="`/tests/insert/${report.id}/summary.csv`" download>summary.csv</a>
          <a :href="`/tests/insert/${report.id}/measurements.csv`" download>measurements.csv</a>
          <a :href="`/tests/insert/${report.id}`" target="_blank">JSON</a>
        </span>
      </header>
      <progress v-if="running" :value="report.completedSteps" :max="report.totalSteps"></progress>
      <p v-if="report.error" class="error">{{ report.error }}</p>

      <div v-if="rows.length > 0" class="table-wrap">
      <table>
        <thead>
          <tr>
            <th class="num">Datensätze</th>
            <th>Datenbank</th>
            <th class="num">n</th>
            <th class="num">Mittelwert (ms)</th>
            <th class="num">Median (ms)</th>
            <th class="num">Min (ms)</th>
            <th class="num">Max (ms)</th>
            <th class="num">Std.-Abw. (ms)</th>
            <th class="num">Datensätze/s</th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="s in rows" :key="`${s.scale}-${s.database}`">
            <td class="num">{{ s.scale.toLocaleString('de-AT') }}</td>
            <td><span class="db-tag" :data-db="s.database">{{ s.database }}</span></td>
            <td class="num">{{ s.n }}</td>
            <td :class="['num', { fastest: s.fastest }]">{{ fmt(s.meanMs) }}</td>
            <td class="num">{{ fmt(s.medianMs) }}</td>
            <td class="num">{{ fmt(s.minMs) }}</td>
            <td class="num">{{ fmt(s.maxMs) }}</td>
            <td class="num">{{ fmt(s.stddevMs) }}</td>
            <td class="num">{{ rate(s) }}</td>
          </tr>
        </tbody>
      </table>
      </div>
    </article>
  </section>
</template>
