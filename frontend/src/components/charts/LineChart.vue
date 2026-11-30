<script setup lang="ts">
import { computed } from 'vue'

// linien diagramm in svg, keine externe lib.
// x = labels (z. b. skalierungen), y = values pro serie (null = lücke in der linie)
// log = y-achse logarithmisch (sinnvoll wenn zeiten über größenordnungen streuen)

export interface LineSeries {
  name: string
  /** css-var suffix fuer die farbe, z. b. "rel" -> var(--db-rel); leer = accent */
  color?: string
  values: (number | null)[]
}

const props = withDefaults(
  defineProps<{
    labels: string[]
    series: LineSeries[]
    log?: boolean
    height?: number
    formatY?: (v: number) => string
    formatX?: (label: string, i: number) => string
  }>(),
  { log: false, height: 240 },
)

const W = 760
const pad = { l: 76, r: 16, t: 14, b: 40 }
const plotW = W - pad.l - pad.r
const plotH = computed(() => props.height - pad.t - pad.b)

function fmt(v: number) {
  return props.formatY ? props.formatY(v) : v.toLocaleString('de-AT')
}

function fmtX(label: string, i: number) {
  return props.formatX ? props.formatX(label, i) : label
}

// ---------- y-achse ----------

const allValues = computed(() =>
  props.series.flatMap((s) => s.values.filter((v): v is number => v !== null && v > 0)),
)

const yMin = computed(() => {
  if (allValues.value.length === 0) return 0
  if (props.log) return Math.pow(10, Math.floor(Math.log10(Math.min(...allValues.value))))
  return 0
})

const yMax = computed(() => {
  if (allValues.value.length === 0) return 1
  return Math.max(...allValues.value) * (props.log ? 1 : 1.04)
})

const y = (v: number) => {
  if (props.log) {
    const lo = Math.log10(Math.max(v, yMin.value))
    const hi = Math.log10(yMax.value)
    const t = hi === lo ? 0.5 : (lo - Math.log10(yMin.value)) / (hi - Math.log10(yMin.value))
    return pad.t + plotH.value * (1 - t)
  }
  return pad.t + plotH.value * (1 - v / yMax.value)
}

const ticks = computed(() => {
  if (allValues.value.length === 0) return []
  if (props.log) {
    const lo = Math.floor(Math.log10(yMin.value))
    const hi = Math.ceil(Math.log10(yMax.value))
    const out: number[] = []
    for (let e = lo; e <= hi; e++) out.push(Math.pow(10, e))
    return out.filter((t) => t >= yMin.value && t <= yMax.value)
  }
  const step = yMax.value / 4
  return [0, 1, 2, 3, 4].map((i) => i * step)
})

// ---------- x-achse ----------

const x = (i: number) => {
  if (props.labels.length <= 1) return pad.l + plotW / 2
  return pad.l + (i / (props.labels.length - 1)) * plotW
}

// linien in segmente zerlegen: null values => neue segment
function segments(values: (number | null)[]) {
  const segs: string[] = []
  let cur: string[] = []
  values.forEach((v, i) => {
    if (v === null) {
      if (cur.length > 1) segs.push(cur.join(' '))
      cur = []
    } else {
      cur.push(`${x(i).toFixed(1)},${y(v).toFixed(1)}`)
    }
  })
  if (cur.length > 1) segs.push(cur.join(' '))
  return segs
}

function points(values: (number | null)[]) {
  return values
    .map((v, i) => (v === null ? null : { x: x(i), y: y(v), v, i }))
    .filter((p): p is { x: number; y: number; v: number; i: number } => p !== null)
}

function fillFor(s: LineSeries) {
  return s.color ? `var(--db-${s.color}, var(--accent))` : 'var(--accent)'
}
</script>

<template>
  <div class="chart">
    <div class="chart-legend">
      <span v-for="s in series" :key="s.name" class="chart-key">
        <i :style="{ background: fillFor(s) }"></i>{{ s.name }}
      </span>
      <span v-if="log" class="chart-log">log-Skala</span>
    </div>
    <svg :viewBox="`0 0 ${W} ${height}`" class="chart-svg" role="img">
      <g v-for="t in ticks" :key="t">
        <line :x1="pad.l" :x2="W - pad.r" :y1="y(t)" :y2="y(t)" class="grid" />
        <text :x="pad.l - 8" :y="y(t) + 4" class="axis" text-anchor="end">{{ fmt(t) }}</text>
      </g>
      <line :x1="pad.l" :x2="W - pad.r" :y1="pad.t + plotH" :y2="pad.t + plotH" class="axis-line" />
      <g v-for="s in series" :key="s.name">
        <path
          v-for="(d, i) in segments(s.values)"
          :key="i"
          :d="`M ${d.replaceAll(' ', ' L ')}`"
          fill="none"
          :stroke="fillFor(s)"
          stroke-width="2"
        />
        <circle
          v-for="p in points(s.values)"
          :key="p.i"
          :cx="p.x"
          :cy="p.y"
          r="3.5"
          :fill="fillFor(s)"
          stroke="var(--surface)"
          stroke-width="1.5"
        >
          <title>{{ s.name }} – {{ labels[p.i] }}: {{ fmt(p.v) }}</title>
        </circle>
      </g>
      <text
        v-for="(label, i) in labels"
        :key="i"
        :x="x(i)"
        :y="height - pad.b + 18"
        class="axis category"
        text-anchor="middle"
      >
        {{ fmtX(label, i) }}
      </text>
    </svg>
  </div>
</template>
