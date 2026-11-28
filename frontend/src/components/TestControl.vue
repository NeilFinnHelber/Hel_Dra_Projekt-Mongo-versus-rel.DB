<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref } from 'vue'
import { api, type BenchmarkResult, type Database } from '../api'

// teststeuerung über den bestehenden BenchmarkRunner (/tests/run, /tests/compare)
// läufe sind async im backend, hier wird gepollt bis keiner mehr RUNNING ist

const SCALES = [100, 1000, 10000, 100000]
const DATABASES: Database[] = ['rel', 'mongo', 'mongo-ref']
const POLL_MS = 2000

const mode = ref<'run' | 'compare'>('compare')
const database = ref<Database>('mongo')
const selectedScales = ref<number[]>([1000])
// testvariante (#14): ohne index, mit index oder beide nacheinander zum direkten vergleich.
// das backend legt die indexe pro lauf an bzw. entfernt sie (BenchmarkRunner.applyIndex)
const variant = ref<'without' | 'with' | 'both'>('without')
const VARIANTS = [
  { value: 'without', label: 'ohne Index' },
  { value: 'with', label: 'mit Index' },
  { value: 'both', label: 'beide (ohne + mit, zum Vergleich)' },
] as const

const results = ref<BenchmarkResult[]>([])
const error = ref<string | null>(null)
const starting = ref(false)
let timer: number | undefined

const running = computed(() => results.value.some((r) => r.status === 'RUNNING'))
const newestFirst = computed(() => [...results.value].sort((a, b) => b.id - a.id))

async function loadResults() {
  try {
    results.value = await api.results()
    error.value = null
  } catch (e) {
    error.value = String(e)
  }
  if (!running.value) {
    stopPolling()
  }
}

function startPolling() {
  if (timer === undefined) {
    timer = window.setInterval(loadResults, POLL_MS)
  }
}

function stopPolling() {
  window.clearInterval(timer)
  timer = undefined
}

async function start() {
  const scales = [...selectedScales.value].sort((a, b) => a - b)
  if (scales.length === 0) {
    error.value = 'Mindestens eine Skalierung wählen.'
    return
  }
  starting.value = true
  try {
    const indexFlags = variant.value === 'both' ? [false, true] : [variant.value === 'with']
    if (mode.value === 'compare') {
      // compare kann beide varianten selbst (index weglassen)
      await api.startCompare(scales, variant.value === 'both' ? undefined : indexFlags[0])
    } else {
      // backend führt die läufe nacheinander aus (single thread)
      for (const scale of scales) {
        for (const index of indexFlags) {
          await api.startRun(database.value, scale, index)
        }
      }
    }
    await loadResults()
    startPolling()
  } catch (e) {
    error.value = String(e)
  } finally {
    starting.value = false
  }
}

/**
 * durationsMs als tabelle: zeile = operation, spalte = datenbank.
 * compare keys haben einen db prefix ("mongo.findAllMs"), run keys nicht ("findAllMs").
 */
function table(r: BenchmarkResult) {
  const columns: string[] = []
  const rows = new Map<string, Record<string, number>>()
  for (const [key, ms] of Object.entries(r.durationsMs)) {
    const m = key.match(/^(rel|mongo-ref|mongo)\.(.+)$/)
    const db = m ? m[1] : r.database
    const op = (m ? m[2] : key).replace(/Ms$/, '')
    if (!columns.includes(db)) columns.push(db)
    rows.set(op, { ...rows.get(op), [db]: ms })
  }
  columns.sort((a, b) => DATABASES.indexOf(a as Database) - DATABASES.indexOf(b as Database))
  return { columns, rows: [...rows.entries()] }
}

/** schnellste db in einer zeile hervorheben (nur bei mehreren spalten) */
function isFastest(values: Record<string, number>, db: string) {
  const all = Object.values(values)
  return all.length > 1 && values[db] === Math.min(...all)
}

onMounted(loadResults)
onUnmounted(stopPolling)
</script>

<template>
  <section class="card">
    <h2>Query-Benchmark: Finds, Updates, Delete, Aggregation</h2>
    <p class="hint">
      Bestehender Benchmark (<code>/tests/run</code>, <code>/tests/compare</code>). Er fügt vorher einen eigenen,
      synthetischen Datensatz ein; die Zeile <code>insertBatch</code> ist deshalb <strong>nicht</strong> die
      INSERT-Messung aus #8 – die steht unten im Insert-Benchmark.
    </p>
    <form class="controls" @submit.prevent="start">
      <fieldset>
        <legend>Art</legend>
        <label><input v-model="mode" type="radio" value="compare" /> Vergleich (rel, mongo, mongo-ref)</label>
        <label><input v-model="mode" type="radio" value="run" /> Einzelne Datenbank, alle Operationen</label>
      </fieldset>

      <fieldset v-if="mode === 'run'">
        <legend>Datenbank</legend>
        <label v-for="db in DATABASES" :key="db">
          <input v-model="database" type="radio" :value="db" /> {{ db }}
        </label>
      </fieldset>

      <fieldset>
        <legend>Skalierung</legend>
        <label v-for="s in SCALES" :key="s">
          <input v-model="selectedScales" type="checkbox" :value="s" /> {{ s.toLocaleString('de-AT') }}
        </label>
      </fieldset>

      <fieldset>
        <legend>Variante</legend>
        <label v-for="v in VARIANTS" :key="v.value">
          <input v-model="variant" type="radio" :value="v.value" /> {{ v.label }}
        </label>
      </fieldset>

      <button type="submit" :disabled="starting">{{ starting ? 'Startet …' : 'Test starten' }}</button>
      <span v-if="running" class="hint">läuft … (Ergebnisse aktualisieren sich automatisch)</span>
    </form>
    <details class="hint index-info">
      <summary>Welche Felder werden indiziert?</summary>
      <ul>
        <li><strong>rel</strong>: <code>customer(address_city)</code>, <code>customer(nickname)</code></li>
        <li><strong>mongo</strong>: <code>customers.address.city</code>, <code>customers.nickname</code></li>
        <li>
          <strong>mongo-ref</strong>: <code>ref_addresses.city</code>, <code>ref_customers.nickname</code>,
          <code>ref_customers.addressId</code>, <code>ref_order_placements.customerId</code>,
          <code>ref_billings.customerId</code>
        </li>
      </ul>
      Ohne Index werden diese Indizes vor dem Lauf entfernt (Primärschlüssel / <code>_id</code> bleiben immer).
    </details>
    <p v-if="error" class="error">{{ error }}</p>
  </section>

  <section class="card">
    <h2>Laufzeiten (Query-Benchmark)</h2>
    <p v-if="newestFirst.length === 0" class="hint">Noch keine Läufe seit dem Start des Backends.</p>

    <article v-for="r in newestFirst" :key="r.id" class="result">
      <header>
        <strong>#{{ r.id }}</strong>
        <span>{{ r.type === 'compare' ? 'Vergleich' : r.database }}</span>
        <span>{{ r.scale.toLocaleString('de-AT') }} Datensätze</span>
        <span :class="['variant', { indexed: r.indexVariant }]">{{ r.indexVariant ? 'mit Index' : 'ohne Index' }}</span>
        <span :class="['status', r.status.toLowerCase()]">{{ r.status }}</span>
        <span v-if="r.type === 'compare' && r.countsMatch !== null" :class="r.countsMatch ? 'ok' : 'error'">
          Ergebnisse {{ r.countsMatch ? 'gleich' : 'unterschiedlich' }}
        </span>
      </header>

      <p v-if="r.error" class="error">{{ r.error }}</p>

      <table v-if="Object.keys(r.durationsMs).length > 0">
        <thead>
          <tr>
            <th>Operation</th>
            <th v-for="db in table(r).columns" :key="db" class="num">{{ db }} (ms)</th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="[op, values] in table(r).rows" :key="op">
            <td>{{ op }}</td>
            <td v-for="db in table(r).columns" :key="db" :class="['num', { fastest: isFastest(values, db) }]">
              {{ values[db] ?? '–' }}
            </td>
          </tr>
        </tbody>
      </table>
    </article>
  </section>
</template>
