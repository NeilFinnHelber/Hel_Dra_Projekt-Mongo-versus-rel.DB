<script setup lang="ts">
import { computed } from 'vue'

// gruppiertes balkendiagramm in svg, keine externe lib.
// series namen sind db-schluessel (rel, mongo, mongo-ref, mongo-schema)
// -> farben kommen aus den --db-* css variablen, wie ueberall sonst

export interface BarGroup {
  label: string
  values: (number | null)[]
}

const props = withDefaults(
  defineProps<{
    groups: BarGroup[]
    /** reihenfolge der balken pro gruppe = reihenfolge in values */
    series: string[]
    height?: number
    formatY?: (v: number) => string
  }>(),
  { height: 240 },
)

const W = 760
const pad = { l: 76, r: 12, t: 14, b: 78 }
const plotW = W - pad.l - pad.r
const plotH = computed(() => props.height - pad.t - pad.b)

function fmt(v: number) {
  return props.formatY ? props.formatY(v) : v.toLocaleString('de-AT')
}

const maxV = computed(() =>
  Math.max(
    1,
    ...props.groups.flatMap((g) => g.values.filter((v): v is number => v !== null)),
  ),
)

// 5 gitterlinien 0..max
const ticks = computed(() => [0, 0.25, 0.5, 0.75, 1].map((f) => f * maxV.value))

const y = (v: number) => pad.t + plotH.value * (1 - v / maxV.value)

const slotW = computed(() => plotW / Math.max(1, props.groups.length))
const innerW = computed(() => slotW.value * 0.72)
const barW = computed(() =>
  Math.max(2, Math.min(30, (innerW.value - 4) / Math.max(1, props.series.length) - 2)),
)

function barX(groupIdx: number, seriesIdx: number) {
  const groupLeft = pad.l + groupIdx * slotW.value + (slotW.value - innerW.value) / 2
  return groupLeft + seriesIdx * ((innerW.value - 4) / props.series.length) + 2
}

function labelX(groupIdx: number) {
  return pad.l + groupIdx * slotW.value + slotW.value / 2
}

function fillFor(name: string) {
  return `var(--db-${name}, var(--accent))`
}
</script>

<template>
  <div class="chart">
    <div class="chart-legend">
      <span v-for="s in series" :key="s" class="chart-key">
        <i :style="{ background: fillFor(s) }"></i>{{ s }}
      </span>
    </div>
    <svg :viewBox="`0 0 ${W} ${height}`" class="chart-svg" role="img">
      <!-- gitter + y-achse -->
      <g v-for="t in ticks" :key="t">
        <line
          :x1="pad.l"
          :x2="W - pad.r"
          :y1="y(t)"
          :y2="y(t)"
          class="grid"
        />
        <text :x="pad.l - 8" :y="y(t) + 4" class="axis" text-anchor="end">
          {{ fmt(t) }}
        </text>
      </g>
      <!-- balken -->
      <g v-for="(g, gi) in groups" :key="g.label">
        <g v-for="(v, si) in g.values" :key="si">
          <rect
            v-if="v !== null"
            :x="barX(gi, si)"
            :y="y(v)"
            :width="barW"
            :height="Math.max(0, pad.t + plotH - y(v))"
            :style="{ fill: fillFor(series[si]) }"
            rx="2"
          >
            <title>{{ series[si] }} – {{ g.label }}: {{ fmt(v) }}</title>
          </rect>
        </g>
        <text
          :x="labelX(gi)"
          :y="height - pad.b + 18"
          class="axis category"
          text-anchor="end"
          :transform="`rotate(-38 ${labelX(gi)} ${height - pad.b + 18})`"
        >
          {{ g.label }}
        </text>
      </g>
    </svg>
  </div>
</template>
