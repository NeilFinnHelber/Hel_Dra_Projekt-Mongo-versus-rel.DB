<script setup lang="ts">
import { watch } from 'vue'
import { activeTab } from './tab'
import DataView from './components/DataView.vue'
import WriteBenchmark from './components/WriteBenchmark.vue'
import RunHistory from './components/RunHistory.vue'
import SchemaValidation from './components/SchemaValidation.vue'
import TestControl from './components/TestControl.vue'

const tab = activeTab
watch(tab, (t) => history.replaceState(null, '', t === 'tests' ? location.pathname : `#${t}`))
</script>

<template>
  <header class="page-header">
    <div class="brand">
      <h1>Videothek – PostgreSQL vs. MongoDB</h1>
    </div>
    <nav class="tabs">
      <button type="button" :class="{ active: tab === 'tests' }" @click="tab = 'tests'">Tests</button>
      <button type="button" :class="{ active: tab === 'results' }" @click="tab = 'results'">Ergebnisse</button>
      <button type="button" :class="{ active: tab === 'data' }" @click="tab = 'data'">Daten</button>
    </nav>
  </header>
  <!-- v-show statt v-if: laufende tests pollen weiter, wenn man den tab wechselt -->
  <main v-show="tab === 'tests'">
    <TestControl />
    <WriteBenchmark
      title="Insert-Benchmark"
      hint="Fügt den kompletten Testdatensatz mehrmals in eine leere Datenbank ein – als Batch oder datensatz für datensatz."
      :operations="[
        { value: 'insert', label: 'Batch (insertMany)' },
        { value: 'insert-one', label: 'einzeln (insertOne)' },
      ]"
    />
    <WriteBenchmark
      title="Update-Benchmark"
      hint="Ändert den Nachnamen – nur für Kunden der häufigsten Stadt oder für alle. Vor jeder Messung werden die Daten neu eingefügt."
      :operations="[
        { value: 'update-filter', label: 'mit Filter' },
        { value: 'update-all', label: 'ohne Filter' },
      ]"
    />
    <WriteBenchmark
      title="Delete-Benchmark"
      hint="Löscht die Kunden der häufigsten Stadt samt Bestellungen. Vor jeder Messung werden die Daten neu eingefügt."
      :operations="[{ value: 'delete-filter', label: 'mit Filter' }]"
    />
    <SchemaValidation />
  </main>
  <!-- v-show: polling läuft weiter, ergebnisse sind beim tab-wechsel aktuell -->
  <main v-show="tab === 'results'">
    <RunHistory />
  </main>
  <main v-if="tab === 'data'">
    <DataView />
  </main>
</template>
