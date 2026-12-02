<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { api, CLOUD_DATABASES, dbLabel, type Database } from '../api'
import { useRuns } from '../runs'
import { activeTab } from '../tab'

// teststeuerung über den bestehenden BenchmarkRunner (/tests/run, /tests/compare).
// die läufe selbst zeigt RunHistory (gemeinsame liste aller benchmarks)

const SCALES = [100, 1000, 10000, 100000]
// cloud ziele (einzelne datenbank) nur, wenn das backend eine cloud datenbank hat
const cloud = ref(false)
const DATABASES = computed<Database[]>(() => ['rel', 'mongo', 'mongo-ref', ...(cloud.value ? CLOUD_DATABASES : [])])

const mode = ref<'run' | 'compare'>('compare')
const database = ref<Database>('mongo')
const selectedScales = ref<number[]>([1000])
// testvariante: ohne index, mit index oder beide nacheinander zum direkten vergleich.
// das backend legt die indexe pro lauf an bzw. entfernt sie (BenchmarkRunner.applyIndex)
const variant = ref<'without' | 'with' | 'both'>('without')
const VARIANTS = [
  { value: 'without', label: 'ohne Index' },
  { value: 'with', label: 'mit Index' },
  { value: 'both', label: 'beide' },
] as const

const { queryRunning: running, refresh } = useRuns()
const error = ref<string | null>(null)
const starting = ref(false)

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
    error.value = null
    activeTab.value = 'results'
    await refresh()
  } catch (e) {
    error.value = String(e)
  } finally {
    starting.value = false
  }
}

onMounted(async () => {
  cloud.value = await api.cloudAvailable()
  await refresh()
})
</script>

<template>
  <section class="card">
    <h2>Query-Benchmark</h2>
    <p class="hint">Finds, Updates, Delete und Aggregation. Insert, Update und Delete mit Wiederholungen haben eigene Benchmarks.</p>
    <form class="controls" @submit.prevent="start">
      <fieldset class="chips">
        <legend>Art</legend>
        <label><input v-model="mode" type="radio" value="compare" /> Vergleich aller Datenbanken</label>
        <label><input v-model="mode" type="radio" value="run" /> Einzelne Datenbank (inkl. Update/Delete)</label>
      </fieldset>

      <fieldset v-if="mode === 'run'" class="chips">
        <legend>Datenbank</legend>
        <label v-for="db in DATABASES" :key="db">
          <input v-model="database" type="radio" :value="db" /> {{ dbLabel(db) }}
        </label>
      </fieldset>

      <fieldset class="chips">
        <legend>Skalierung</legend>
        <label v-for="s in SCALES" :key="s">
          <input v-model="selectedScales" type="checkbox" :value="s" /> {{ s.toLocaleString('de-AT') }}
        </label>
      </fieldset>

      <fieldset class="chips">
        <legend>Variante</legend>
        <label v-for="v in VARIANTS" :key="v.value">
          <input v-model="variant" type="radio" :value="v.value" /> {{ v.label }}
        </label>
      </fieldset>

      <button type="submit" :disabled="starting">{{ starting ? 'Startet …' : 'Test starten' }}</button>
      <span v-if="running" class="hint running-hint">läuft …</span>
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
    </details>
    <p v-if="error" class="error">{{ error }}</p>
  </section>
</template>
