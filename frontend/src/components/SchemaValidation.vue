<script setup lang="ts">
import { ref } from 'vue'
import { api, type SchemaCheckResult } from '../api'

// json-schema der mongodb collection customers: anzeigen und prüfen, ob ungültige
// dokumente abgelehnt werden (POST /tests/schema, temporäre collection).
// den laufzeitvergleich mit/ohne schema macht der write-benchmark (ziel "mongo mit Schema").

const result = ref<SchemaCheckResult | null>(null)
const schema = ref<string | null>(null)
const running = ref(false)
const error = ref<string | null>(null)

async function check() {
  running.value = true
  try {
    result.value = await api.schemaCheck()
    error.value = null
  } catch (e) {
    error.value = String(e)
  } finally {
    running.value = false
  }
}

/** schema erst beim aufklappen laden */
async function loadSchema(event: Event) {
  if ((event.target as HTMLDetailsElement).open && schema.value === null) {
    try {
      schema.value = JSON.stringify(await api.schema(), null, 2)
    } catch (e) {
      schema.value = String(e)
    }
  }
}
</script>

<template>
  <section class="card">
    <h2>JSON-Schema</h2>
    <p class="hint">
      Prüft, ob MongoDB ungültige Kunden-Dokumente ablehnt. Die Laufzeit mit und ohne Schema misst der
      Write-Benchmark („mongo mit Schema“).
    </p>
    <div class="form-actions">
      <button type="button" :disabled="running" @click="check">{{ running ? 'Prüft …' : 'Validierung testen' }}</button>
      <span v-if="result" :class="result.allPassed ? 'ok' : 'error'">
        {{ result.allPassed ? '✓ alle Fälle wie erwartet' : '✕ nicht alle Fälle wie erwartet' }}
      </span>
      <span v-if="result" class="hint">Schema auf customers {{ result.schemaActiveOnCustomers ? 'aktiv' : 'nicht aktiv' }}</span>
    </div>
    <p v-if="error" class="error">{{ error }}</p>

    <ul v-if="result" class="check-list">
      <li v-for="c in result.cases" :key="c.name">
        <span :class="['check-badge', c.passed ? 'pass' : 'fail']">{{ c.passed ? '✓' : '✕' }}</span>
        <span>{{ c.description }}</span>
        <span class="result-text">{{ c.rejected ? 'abgelehnt' : 'angenommen' }}</span>
      </li>
    </ul>

    <details class="index-info" @toggle="loadSchema">
      <summary>Schema anzeigen</summary>
      <pre class="json">{{ schema ?? 'lädt …' }}</pre>
    </details>
  </section>
</template>
