<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { api, type Database } from '../api'
import { useRuns } from '../runs'

// insert benchmark über /tests/insert: kompletter datensatz in eine leere db,
// warmups + wiederholungen, statistik. die läufe zeigt RunHistory.

const DATABASES: Database[] = ['rel', 'mongo', 'mongo-ref']
const SCALES = [100, 1000, 10000, 100000]

const available = ref<boolean | null>(null)
const databases = ref<Database[]>([...DATABASES])
const scales = ref<number[]>([100, 1000])
const repetitions = ref(5)
const warmups = ref(1)

const { insertRunning: running, refresh } = useRuns()
const error = ref<string | null>(null)
const starting = ref(false)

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
    await api.startInsert({
      databases: databases.value,
      scales: [...scales.value].sort((a, b) => a - b),
      repetitions: repetitions.value,
      warmups: warmups.value,
    })
    error.value = null
    await refresh()
  } catch (e) {
    error.value = String(e)
  } finally {
    starting.value = false
  }
}

onMounted(async () => {
  available.value = await api.insertAvailable().catch(() => false)
})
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

  </section>
</template>
