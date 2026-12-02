<script setup lang="ts">
import { computed, onMounted } from 'vue'
import { DATABASE_LABELS, dbLabel, type BenchmarkResult, type Database, type Operation, type WriteReport, type WriteSummary } from '../api'
import { useRuns } from '../runs'
import BarChart, { type BarGroup } from './charts/BarChart.vue'
import LineChart, { type LineSeries } from './charts/LineChart.vue'

// alle läufe aller benchmark-arten in einer liste, neueste zuerst, einklappbar.
// jede art hat ihren eigenen anzeige-block (kind), weitere arten kommen als weiterer block dazu.

const DATABASES: Database[] = ['rel', 'mongo', 'mongo-schema', 'mongo-ref', 'mongo-cloud', 'mongo-ref-cloud']
const OPERATION_LABELS: Record<Operation, string> = {
  insert: 'Insert (Batch)',
  'insert-one': 'Insert einzeln',
  'update-filter': 'Update mit Filter',
  'update-all': 'Update ohne Filter',
  'delete-filter': 'Delete mit Filter',
}
const OPERATIONS = Object.keys(OPERATION_LABELS) as Operation[]

const { queryRuns, writeRuns, error, refresh } = useRuns()

type Run = { kind: 'query'; key: string; startedAt: string; run: BenchmarkResult } | { kind: 'write'; key: string; startedAt: string; run: WriteReport }

const runs = computed<Run[]>(() =>
  [
    ...queryRuns.value.map((run) => ({ kind: 'query' as const, key: `query-${run.id}`, startedAt: run.startedAt, run })),
    ...writeRuns.value.map((run) => ({ kind: 'write' as const, key: `write-${run.id}`, startedAt: run.startedAt, run })),
  ].sort((a, b) => b.startedAt.localeCompare(a.startedAt)),
)

// ---------- query-benchmark ----------

/**
 * durationsMs als tabelle: zeile = operation, spalte = datenbank.
 * compare keys haben einen db prefix ("mongo.findAllMs"), run keys nicht ("findAllMs").
 */
function queryTable(r: BenchmarkResult) {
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

// ---------- write-benchmark ----------

/**
 * zeilen nach operation, skalierung, datenbank sortiert; schnellster mittelwert pro
 * (operation, skalierung) markiert, neue gruppe = obere trennlinie
 */
function writeRows(r: WriteReport) {
  const group = (s: WriteSummary) => `${s.operation}|${s.scale}`
  const list = [...(r.summaries ?? [])].sort(
    (a, b) =>
      OPERATIONS.indexOf(a.operation) - OPERATIONS.indexOf(b.operation) ||
      a.scale - b.scale ||
      DATABASES.indexOf(a.database) - DATABASES.indexOf(b.database),
  )
  const fastest = new Map<string, number>()
  for (const s of list) {
    fastest.set(group(s), Math.min(fastest.get(group(s)) ?? Infinity, s.meanMs))
  }
  return list.map((s, i) => ({
    ...s,
    firstOfGroup: i > 0 && group(list[i - 1]) !== group(s),
    fastest: list.filter((x) => group(x) === group(s)).length > 1 && s.meanMs === fastest.get(group(s)),
  }))
}

/** typ-label: Insert / Update / Delete, gemischte läufe (z. b. aus k6 MODE=write) als Write */
function writeKind(ops: Operation[]) {
  if (ops.every((o) => o === 'insert' || o === 'insert-one')) return 'Insert'
  if (ops.every((o) => o.startsWith('update'))) return 'Update'
  if (ops.every((o) => o.startsWith('delete'))) return 'Delete'
  return 'Write'
}

// ---------- diagramme ----------

/** ms kompakt: unter 1 s als zahl, darüber in sekunden */
function fmtMs(v: number) {
  if (v >= 1000) return `${(v / 1000).toLocaleString('de-AT', { maximumFractionDigits: 1 })} s`
  return v.toLocaleString('de-AT', { maximumFractionDigits: 0 })
}

/** query-lauf -> balken: x = operation, balken = datenbank */
function queryChart(r: BenchmarkResult): { groups: BarGroup[]; series: string[] } {
  const { columns, rows } = queryTable(r)
  return {
    series: columns,
    groups: rows.map(([op, values]) => ({
      label: op,
      values: columns.map((db) => values[db] ?? null),
    })),
  }
}

interface WriteChart {
  title: string
  labels: string[]
  series: LineSeries[]
}

/** write-lauf -> je operation ein liniendiagramm: x = skalierung, linien = datenbank */
function writeCharts(r: WriteReport): WriteChart[] {
  return OPERATIONS.filter((op) => r.summaries.some((s) => s.operation === op)).map((op) => {
    const rows = r.summaries.filter((s) => s.operation === op)
    const scales = [...new Set(rows.map((s) => s.scale))].sort((a, b) => a - b)
    const dbs = DATABASES.filter((d) => rows.some((s) => s.database === d))
    return {
      title: OPERATION_LABELS[op],
      labels: scales.map((s) => s.toLocaleString('de-AT')),
      series: dbs.map((d) => ({
        name: DATABASE_LABELS[d],
        color: d,
        values: scales.map(
          (sc) => rows.find((s) => s.database === d && s.scale === sc)?.meanMs ?? null,
        ),
      })),
    }
  })
}

function fmt(ms: number) {
  return ms.toLocaleString('de-AT', { minimumFractionDigits: 1, maximumFractionDigits: 1 })
}

function rate(s: WriteSummary) {
  return Math.round(s.recordsPerSecond).toLocaleString('de-AT')
}

/** bytes -> lesbare größe (KB/MB/GB) */
function fmtBytes(bytes: number | null) {
  if (bytes === null || bytes === undefined) return '–'
  if (bytes >= 1 << 30) return `${(bytes / (1 << 30)).toLocaleString('de-AT', { maximumFractionDigits: 2 })} GB`
  if (bytes >= 1 << 20) return `${(bytes / (1 << 20)).toLocaleString('de-AT', { maximumFractionDigits: 1 })} MB`
  if (bytes >= 1 << 10) return `${(bytes / (1 << 10)).toLocaleString('de-AT', { maximumFractionDigits: 1 })} KB`
  return `${bytes} B`
}

onMounted(refresh)
</script>

<template>
  <section class="card">
    <h2>Laufzeiten</h2>
    <p v-if="error" class="error">{{ error }}</p>
    <p v-if="runs.length === 0" class="hint empty">Noch keine Läufe.</p>

    <!-- neuester lauf offen, ältere zugeklappt (klick auf die kopfzeile öffnet/schließt) -->
    <details v-for="(entry, i) in runs" :key="entry.key" class="result" :open="i === 0">
      <!-- ---------- query-benchmark ---------- -->
      <template v-if="entry.kind === 'query'">
        <summary>
          <span class="kind">Query</span>
          <strong>Lauf {{ entry.run.id }}</strong>
          <span class="result-title" :data-db="entry.run.type === 'compare' ? undefined : entry.run.database">{{
            entry.run.type === 'compare' ? 'Vergleich' : dbLabel(entry.run.database)
          }}</span>
          <span>{{ entry.run.scale.toLocaleString('de-AT') }} Datensätze</span>
          <span :class="['variant', { indexed: entry.run.indexVariant }]">{{
            entry.run.indexVariant ? 'mit Index' : 'ohne Index'
          }}</span>
          <span :class="['status', entry.run.status.toLowerCase()]">{{ entry.run.status }}</span>
          <span
            v-if="entry.run.type === 'compare' && entry.run.countsMatch !== null"
            :class="entry.run.countsMatch ? 'ok' : 'error'"
          >
            Ergebnisse {{ entry.run.countsMatch ? 'gleich' : 'unterschiedlich' }}
          </span>
        </summary>

        <p v-if="entry.run.error" class="error">{{ entry.run.error }}</p>
        <div v-if="Object.keys(entry.run.durationsMs).length > 0" class="table-wrap">
          <table>
            <thead>
              <tr>
                <th>Operation</th>
                <th v-for="db in queryTable(entry.run).columns" :key="db" class="num" :data-db="db">{{ dbLabel(db) }} (ms)</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="[op, values] in queryTable(entry.run).rows" :key="op">
                <td>{{ op }}</td>
                <td
                  v-for="db in queryTable(entry.run).columns"
                  :key="db"
                  :class="['num', { fastest: isFastest(values, db) }]"
                >
                  {{ values[db] ?? '–' }}
                </td>
              </tr>
            </tbody>
          </table>
        </div>
        <BarChart
          v-if="queryChart(entry.run).groups.length > 0"
          class="chart-block"
          :groups="queryChart(entry.run).groups"
          :series="queryChart(entry.run).series"
          :format-y="fmtMs"
        />
      </template>

      <!-- ---------- write-benchmark ---------- -->
      <template v-else-if="entry.kind === 'write'">
        <summary>
          <span class="kind write">{{ writeKind(entry.run.config.operations) }}</span>
          <strong>Lauf {{ entry.run.id }}</strong>
          <span class="result-title">{{ entry.run.config.operations.map((o) => OPERATION_LABELS[o]).join(', ') }}</span>
          <span>{{ entry.run.config.databases.map((d) => DATABASE_LABELS[d]).join(', ') }}</span>
          <span>{{ entry.run.config.scales.map((s) => s.toLocaleString('de-AT')).join(' / ') }} Datensätze</span>
          <span>{{ entry.run.config.repetitions }} Wiederholungen</span>
          <span :class="['status', entry.run.status.toLowerCase()]">{{ entry.run.status }}</span>
          <span v-if="entry.run.status === 'RUNNING'" class="hint running-hint">
            {{ entry.run.completedSteps }} / {{ entry.run.totalSteps }} Messungen
          </span>
        </summary>

        <progress
          v-if="entry.run.status === 'RUNNING'"
          :value="entry.run.completedSteps"
          :max="entry.run.totalSteps"
        ></progress>
        <p v-if="entry.run.error" class="error">{{ entry.run.error }}</p>
        <p class="hint">
          Gemessen von k6 (HTTP-Aufruf der Operation{{
            entry.run.environment?.k6Source === 'frontend' ? ', aus dem Frontend gestartet' : entry.run.environment?.k6Source === 'cli' ? ', über docker compose gestartet' : ''
          }}).
          <template v-if="entry.run.baseline">
            Leerer Request zum Vergleich (HTTP-Anteil): Mittelwert {{ fmt(entry.run.baseline.meanMs) }} ms,
            Median {{ fmt(entry.run.baseline.medianMs) }} ms.
          </template>
        </p>
        <div v-if="writeRows(entry.run).length > 0" class="table-wrap">
          <table>
            <thead>
              <tr>
                <th>Operation</th>
                <th class="num">Datensätze</th>
                <th>Datenbank</th>
                <th class="num">n</th>
                <th class="num">Mittelwert (ms)</th>
                <th class="num">Median (ms)</th>
                <th class="num">Min (ms)</th>
                <th class="num">Max (ms)</th>
                <th class="num">Std.-Abw. (ms)</th>
                <th class="num">Betroffen</th>
                <th class="num">Datensätze/s</th>
                <th class="num">Speicher</th>
              </tr>
            </thead>
            <tbody>
              <tr
                v-for="s in writeRows(entry.run)"
                :key="`${s.operation}-${s.scale}-${s.database}`"
                :class="{ 'group-start': s.firstOfGroup }"
              >
                <td>{{ OPERATION_LABELS[s.operation] }}</td>
                <td class="num">{{ s.scale.toLocaleString('de-AT') }}</td>
                <td><span class="db-tag" :data-db="s.database">{{ DATABASE_LABELS[s.database] }}</span></td>
                <td class="num">{{ s.n }}</td>
                <td :class="['num', { fastest: s.fastest }]">{{ fmt(s.meanMs) }}</td>
                <td class="num">{{ fmt(s.medianMs) }}</td>
                <td class="num">{{ fmt(s.minMs) }}</td>
                <td class="num">{{ fmt(s.maxMs) }}</td>
                <td class="num">{{ fmt(s.stddevMs) }}</td>
                <td class="num">{{ s.records.toLocaleString('de-AT') }}</td>
                <td class="num">{{ rate(s) }}</td>
                <td class="num">{{ fmtBytes(s.storageBytes) }}</td>
              </tr>
            </tbody>
          </table>
        </div>
        <div
          v-for="chart in writeCharts(entry.run)"
          :key="chart.title"
          class="chart-block"
        >
          <h3 class="chart-title">{{ chart.title }} – Mittelwert über die Skalierung</h3>
          <LineChart
            :labels="chart.labels"
            :series="chart.series"
            log
            :format-y="fmtMs"
          />
        </div>
        <p v-if="entry.run.status !== 'RUNNING' && entry.run.finishedAt" class="downloads">
          <a :href="`/tests/write/${entry.run.id}/summary.csv`" download>summary.csv</a>
          <a :href="`/tests/write/${entry.run.id}/measurements.csv`" download>measurements.csv</a>
          <a :href="`/tests/write/${entry.run.id}`" target="_blank">JSON</a>
        </p>
      </template>
    </details>
  </section>
</template>
