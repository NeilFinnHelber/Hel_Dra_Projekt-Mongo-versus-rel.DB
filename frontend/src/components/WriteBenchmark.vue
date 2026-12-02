<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { api, CLOUD_DATABASES, DATABASE_LABELS, type Database, type Operation } from '../api'
import { useRuns } from '../runs'
import { activeTab } from '../tab'

// eine karte des write benchmarks. App.vue nutzt sie dreimal: insert, update, delete.
// "starten" lässt das backend k6 aufrufen (POST /tests/write/k6) -> GEMESSEN WIRD IN K6,
// genauso wie beim aufruf über docker compose. pro messung wird die db vorher neu befüllt.
// den lauf meldet k6 ans backend, RunHistory zeigt ihn.

const props = defineProps<{
  title: string
  hint: string
  /** operationen dieser karte; bei mehreren erscheint eine auswahl */
  operations: { value: Operation; label: string }[]
}>()

// mongo-schema = gleiche collection mit json-schema validator -> laufzeitvergleich mit/ohne schema
// cloud ziele nur, wenn das backend eine cloud datenbank konfiguriert hat
const cloud = ref(false)
const DATABASES = computed<Database[]>(() => [
  'rel', 'mongo', 'mongo-schema', 'mongo-ref', ...(cloud.value ? CLOUD_DATABASES : []),
])
const SCALES = [100, 1000, 10000, 100000]
const COMMAND = 'docker compose -f docker-compose.yml -f docker-compose.benchmark.yml run --rm k6'

const operations = ref<Operation[]>(props.operations.map((o) => o.value))
const databases = ref<Database[]>(['rel', 'mongo', 'mongo-ref'])
const scales = ref<number[]>([100, 1000])
const repetitions = ref(5)
const warmups = ref(1)

const { k6, writeRunning: running, refresh } = useRuns()
const error = ref<string | null>(null)
const starting = ref(false)
const loaded = ref(false)

/** k6 im backend vorhanden? (nur wenn das backend im container läuft) */
const available = computed(() => k6.value?.available === true)

/** letzter k6 lauf gehört zu dieser karte und ist fehlgeschlagen -> ausgabe zeigen */
const failed = computed(() => {
  const s = k6.value
  if (!s || s.running || !s.error || !s.config) return false
  return s.config.operations.some((o) => props.operations.some((p) => p.value === o))
})

async function start() {
  if (operations.value.length === 0 || databases.value.length === 0 || scales.value.length === 0) {
    error.value = 'Mindestens eine Operation, eine Datenbank und eine Skalierung wählen.'
    return
  }
  const total =
    operations.value.length * databases.value.length * scales.value.length * (warmups.value + repetitions.value)
  if (!confirm(`${total} Messungen mit k6 starten? Die gewählten Datenbanken werden geleert.`)) {
    return
  }
  starting.value = true
  try {
    await api.startK6({
      operations: operations.value,
      databases: databases.value,
      scales: [...scales.value].sort((a, b) => a - b),
      repetitions: repetitions.value,
      warmups: warmups.value,
    })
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
  loaded.value = true
})
</script>

<template>
  <section class="card">
    <h2>{{ title }}</h2>
    <p class="hint">{{ hint }} Gemessen wird mit <strong>k6</strong>.</p>

    <template v-if="loaded && !available">
      <p class="error">
        k6 nicht verfügbar – Backend im Container starten: <code>docker compose up -d --build app</code>.
      </p>
      <p class="hint">Alternativ im Terminal: <code>MODE=write {{ COMMAND }}</code></p>
    </template>

    <form v-if="available" class="controls" @submit.prevent="start">
      <fieldset v-if="props.operations.length > 1" class="chips">
        <legend>Variante</legend>
        <label v-for="o in props.operations" :key="o.value">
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
        {{ running ? 'k6 läuft …' : starting ? 'Startet …' : `${title} mit k6 starten` }}
      </button>
    </form>
    <p v-if="error" class="error">{{ error }}</p>

    <details v-if="failed && k6" class="k6-log">
      <summary class="error">{{ k6.error }} – k6-Ausgabe anzeigen</summary>
      <pre>{{ k6.log.join('\n') }}</pre>
    </details>
  </section>
</template>

<style scoped>
.k6-log pre {
  max-height: 20rem;
  overflow: auto;
  font-size: 0.8rem;
  white-space: pre-wrap;
}
</style>
