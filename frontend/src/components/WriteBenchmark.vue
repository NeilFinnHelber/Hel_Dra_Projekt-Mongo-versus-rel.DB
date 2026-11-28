<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { api, DATABASE_LABELS, type Database, type Operation } from '../api'
import { useRuns } from '../runs'

// write benchmark über /tests/write: insert, update mit/ohne filter, delete mit filter.
// vor jeder messung wird die db geleert und neu befüllt, damit sich die tests nicht stören.
// die läufe zeigt RunHistory.

// mongo-schema = gleiche collection mit json-schema validator -> laufzeitvergleich mit/ohne schema
const DATABASES: Database[] = ['rel', 'mongo', 'mongo-schema', 'mongo-ref']
const SCALES = [100, 1000, 10000, 100000]
const OPERATIONS: { value: Operation; label: string }[] = [
  { value: 'insert', label: 'Insert' },
  { value: 'update-filter', label: 'Update mit Filter' },
  { value: 'update-all', label: 'Update ohne Filter' },
  { value: 'delete-filter', label: 'Delete mit Filter' },
]

const available = ref<boolean | null>(null)
const operations = ref<Operation[]>(OPERATIONS.map((o) => o.value))
const databases = ref<Database[]>(['rel', 'mongo', 'mongo-ref'])
const scales = ref<number[]>([100, 1000])
const repetitions = ref(5)
const warmups = ref(1)

const { writeRunning: running, refresh } = useRuns()
const error = ref<string | null>(null)
const starting = ref(false)

async function start() {
  if (operations.value.length === 0 || databases.value.length === 0 || scales.value.length === 0) {
    error.value = 'Mindestens eine Operation, eine Datenbank und eine Skalierung wählen.'
    return
  }
  const total =
    operations.value.length * databases.value.length * scales.value.length * (warmups.value + repetitions.value)
  if (!confirm(`${total} Messungen starten? Die gewählten Datenbanken werden geleert.`)) {
    return
  }
  starting.value = true
  try {
    await api.startWrite({
      operations: operations.value,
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
  available.value = await api.writeAvailable().catch(() => false)
})
</script>

<template>
  <section class="card">
    <h2>Write-Benchmark</h2>
    <p class="hint">
      Insert, Update und Delete mit Wiederholungen. Vor jeder Messung werden die Daten neu eingefügt; gefiltert wird
      nach der häufigsten Stadt.
    </p>

    <p v-if="available === false" class="error">
      Nicht verfügbar – Backend mit <code>docker compose up -d</code> starten.
    </p>

    <form v-if="available" class="controls" @submit.prevent="start">
      <fieldset class="chips">
        <legend>Operationen</legend>
        <label v-for="o in OPERATIONS" :key="o.value">
          <input v-model="operations" type="checkbox" :value="o.value" /> {{ o.label }}
        </label>
      </fieldset>
      <fieldset class="chips">
        <legend>Datenbanken</legend>
        <label v-for="db in DATABASES" :key="db">
          <input v-model="databases" type="checkbox" :value="db" /> {{ DATABASE_LABELS[db] }}
        </label>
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
        {{ running ? 'Läuft …' : starting ? 'Startet …' : 'Write-Benchmark starten' }}
      </button>
    </form>
    <p v-if="error" class="error">{{ error }}</p>
  </section>
</template>
