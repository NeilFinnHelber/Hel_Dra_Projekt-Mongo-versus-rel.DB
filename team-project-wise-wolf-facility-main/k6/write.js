// write benchmark (insert, update mit/ohne filter, delete mit filter) - k6 misst
//
// die app führt nur die einzelnen schritte aus (WriteOperations), k6 macht den rest:
//
//   lauf anmelden            POST /tests/write/runs      config normalisieren + validieren (ungültig -> 400, nichts gelöscht)
//   pro skalierung -> operation -> wiederholung (erst warmups) -> datenbank (reihenfolge rotiert):
//     prepare                POST /tests/write/prepare   nicht gemessen: db leeren, bei update/delete datensatz neu einfügen
//     http baseline          GET  /tests/write/ping      leerer request = http anteil einer messung (nur zur einordnung)
//     execute                POST /tests/write/execute   GEMESSEN: res.timings.duration (senden + server + empfangen)
//     verify                 POST /tests/write/verify    nicht gemessen: betroffene datensätze + db zustand
//     stand melden           PUT  /tests/write/runs/{id} fortschritt fürs frontend
//   statistik (mittelwert, median, min, max, std.-abw.) + csv hier in k6, am ende an die app (frontend)
//   POST /tests/write/finish json-schema auf customers wiederherstellen
//
// REPORT_URL (compose: http://app:8080): die läufe zusätzlich an diese app melden, damit das frontend
// sie sieht (k6 misst gegen benchmark-app, das frontend spricht mit app). best effort: ist die app
// nicht erreichbar, gibt es nur eine warnung.
//
// gestartet über benchmark.js (MODE=insert / MODE=write), siehe docs/write-benchmark.md

import http from 'k6/http';
import { check } from 'k6';
import { Trend } from 'k6/metrics';

// k6 metriken (erscheinen im normalen k6 summary), tags: operation, database, scale, warmup
const executeTrend = new Trend('write_execute_duration', true);
const baselineTrend = new Trend('write_http_baseline', true);

const JSON_HEADERS = { 'Content-Type': 'application/json' };
// prepare fügt bei 100.000 kunden den ganzen datensatz ein, delete auf rel dauert lange
const LONG = '30m';

// storageBytes = speicherbedarf nach einem insert (von /verify, nicht gemessen), sonst leer
export const MEASUREMENT_HEADER =
  'id,database,scale,indexVariant,status,operation,durationMs,repetition,warmup,records,storageBytes,httpBaselineMs';
export const SUMMARY_HEADER =
  'operation,database,scale,n,meanMs,medianMs,minMs,maxMs,stddevMs,records,recordsPerSecond,storageBytes';

// insert-one = datensatz für datensatz (insertOne / einzeiliger jdbc insert) statt batch
const ALL_OPERATIONS = ['insert', 'insert-one', 'update-filter', 'update-all', 'delete-filter'];

function csvList(value) {
  return value.split(',').map((v) => v.trim()).filter((v) => v !== '');
}

/** config aus env vars, nur gesetzte werte mitschicken, rest = defaults der app */
function configFromEnv(mode) {
  const body = {
    operations: __ENV.OPERATIONS ? csvList(__ENV.OPERATIONS) : mode === 'insert' ? ['insert'] : ALL_OPERATIONS,
  };
  if (__ENV.DATABASES) body.databases = csvList(__ENV.DATABASES);
  if (__ENV.SCALES) body.scales = csvList(__ENV.SCALES).map(Number);
  if (__ENV.REPETITIONS) body.repetitions = Number(__ENV.REPETITIONS);
  if (__ENV.WARMUPS) body.warmups = Number(__ENV.WARMUPS);
  if (__ENV.SEED) body.seed = Number(__ENV.SEED);
  if (__ENV.CHUNK_SIZE) body.chunkSize = Number(__ENV.CHUNK_SIZE);
  return body;
}

/** reihenfolge pro wiederholung verschieben, damit keine db immer als erste/letzte läuft */
export function rotate(list, run) {
  return list.map((_, i) => list[(i + run) % list.length]);
}

function post(url, body, tags) {
  return http.post(url, JSON.stringify(body), { headers: JSON_HEADERS, timeout: LONG, tags: tags });
}

function errorOf(res) {
  try {
    return res.json('error') || `HTTP ${res.status}`;
  } catch (e) {
    return `HTTP ${res.status} ${res.body}`;
  }
}

// ---------- statistik + csv ----------

function stats(values) {
  const ms = [...values].sort((a, b) => a - b);
  const n = ms.length;
  const mean = ms.reduce((s, v) => s + v, 0) / n;
  const median = n % 2 === 1 ? ms[(n - 1) / 2] : (ms[n / 2 - 1] + ms[n / 2]) / 2;
  const sq = ms.reduce((s, v) => s + (v - mean) * (v - mean), 0);
  // stichproben standardabweichung (n-1), bei n=1 -> 0
  const stddev = n > 1 ? Math.sqrt(sq / (n - 1)) : 0;
  return { n, meanMs: mean, medianMs: median, minMs: ms[0], maxMs: ms[n - 1], stddevMs: stddev };
}

/** pro (operation, db, skalierung), nur gemessene läufe (ohne warmups), reihenfolge der ersten messung */
export function summarize(measurements) {
  const groups = new Map();
  measurements
    .filter((m) => !m.warmup)
    .forEach((m) => {
      const key = `${m.operation}|${m.database}|${m.scale}`;
      if (!groups.has(key)) groups.set(key, []);
      groups.get(key).push(m);
    });
  return [...groups.values()].map((group) => {
    const first = group[0];
    const s = stats(group.map((m) => m.durationMs));
    // speicher ist pro datensatz konstant -> ersten vorhandenen wert der gruppe nehmen
    const storage = group.map((m) => m.storageBytes).find((b) => b !== null && b !== undefined);
    return {
      operation: first.operation,
      database: first.database,
      scale: first.scale,
      ...s,
      records: first.records,
      recordsPerSecond: s.meanMs > 0 ? first.records / (s.meanMs / 1000) : 0,
      storageBytes: storage === undefined ? null : storage,
    };
  });
}

const num = (v) => (v === null || v === undefined ? '' : v.toFixed(3));
const int = (v) => (v === null || v === undefined ? '' : String(v));

export function measurementsCsv(measurements) {
  const rows = measurements.map((m) =>
    [m.id, m.database, m.scale, false, 'FINISHED', m.operation, num(m.durationMs), m.repetition, m.warmup,
      m.records, int(m.storageBytes), num(m.httpBaselineMs)].join(','),
  );
  return [MEASUREMENT_HEADER, ...rows].join('\n') + '\n';
}

export function summaryCsv(summaries) {
  const rows = summaries.map((s) =>
    [s.operation, s.database, s.scale, s.n, num(s.meanMs), num(s.medianMs), num(s.minMs), num(s.maxMs),
      num(s.stddevMs), s.records, num(s.recordsPerSecond), int(s.storageBytes)].join(','),
  );
  return [SUMMARY_HEADER, ...rows].join('\n') + '\n';
}

// ---------- ablauf ----------

/**
 * nach einem abbruch (strg+c) aus handleSummary aufgerufen: laufende läufe bei der app (und bei
 * REPORT_URL) als ABORTED markieren und das json-schema wiederherstellen
 */
export function abortWriteRuns(baseUrl) {
  const urls = [baseUrl];
  const report = (__ENV.REPORT_URL || '').replace(/\/$/, '');
  if (report && report !== baseUrl) urls.push(report);
  urls.forEach((url) => {
    const res = http.post(`${url}/tests/write/runs/abort`, null, { timeout: '10s', tags: { name: 'write_abort' } });
    if (res.status === 200) {
      console.warn(`abbruch an ${url} gemeldet (${res.json('aborted')} lauf/läufe -> ABORTED)`);
    }
  });
}

/** lauf zusätzlich bei REPORT_URL anlegen (fürs frontend), null wenn nicht gesetzt / nicht erreichbar */
function createMirror(baseUrl, config) {
  const url = (__ENV.REPORT_URL || '').replace(/\/$/, '');
  if (!url || url === baseUrl) return null;
  const res = http.post(`${url}/tests/write/runs`, JSON.stringify(config),
    { headers: JSON_HEADERS, timeout: '5s', tags: { name: 'write_report' } });
  if (res.status !== 201) {
    console.warn(`lauf nicht an ${url} gemeldet (frontend sieht ihn nicht): ${res.error || errorOf(res)}`);
    return null;
  }
  console.log(`lauf wird zusätzlich an ${url} gemeldet (frontend), dort id ${res.json('id')}`);
  return { url, id: res.json('id') };
}

/**
 * führt den kompletten write benchmark aus (läuft in setup(), single vu, alles nacheinander)
 * @return { report, measurementsCsv, summaryCsv } oder null, wenn der lauf nicht starten konnte
 */
export function runWriteBenchmark(baseUrl, mode) {
  const base = `${baseUrl}/tests/write`;

  const created = post(`${base}/runs`, configFromEnv(mode));
  check(created, { 'write run angelegt (201)': (r) => r.status === 201 });
  if (created.status !== 201) {
    console.error(`write benchmark nicht gestartet: ${errorOf(created)}`);
    return null;
  }
  const run = created.json();
  const config = run.config;
  console.log(`write benchmark ${run.id}: ${JSON.stringify(config)} -> ${run.totalSteps} messungen`);

  const mirror = createMirror(baseUrl, config);

  const state = { status: 'RUNNING', completedSteps: 0, error: null, environment: {}, measurements: [] };
  const push = (extra) => {
    const body = JSON.stringify({ ...state, ...extra });
    const params = { headers: JSON_HEADERS, tags: { name: 'write_progress' } };
    http.put(`${base}/runs/${run.id}`, body, params);
    if (mirror) http.put(`${mirror.url}/tests/write/runs/${mirror.id}`, body, params);
  };

  const env = http.get(`${base}/environment?databases=${config.databases.join(',')}`);
  if (env.status === 200) state.environment = env.json();
  // cli = docker compose run (k6 container -> benchmark-app), frontend = von der app gestartet (gleicher container)
  state.environment.k6Source = __ENV.K6_SOURCE || 'cli';
  push();

  const baselines = [];
  try {
    for (const scale of config.scales) {
      for (const operation of config.operations) {
        const total = config.warmups + config.repetitions;
        for (let i = 0; i < total; i++) {
          const warmup = i < config.warmups;
          const repetition = warmup ? i + 1 : i - config.warmups + 1;
          for (const database of rotate(config.databases, i)) {
            const step = { operation, database, scale, seed: config.seed, chunkSize: config.chunkSize };
            const tags = { operation, database, scale: String(scale), warmup: String(warmup) };

            // nicht gemessen
            const prep = post(`${base}/prepare`, step, { name: 'write_prepare' });
            if (prep.status !== 200) throw new Error(`prepare ${database} ${operation}: ${errorOf(prep)}`);
            // lebenszeichen vor der (evtl. minutenlangen) messung, siehe WriteRunStore.STALE_AFTER
            push();

            // http anteil: leerer request direkt vor der messung, gleiche verbindung
            const ping = http.get(`${base}/ping`, { tags: { name: 'write_ping' } });
            baselineTrend.add(ping.timings.duration, tags);
            baselines.push(ping.timings.duration);

            // GEMESSEN
            const startedAt = new Date().toISOString();
            const ex = post(`${base}/execute`, step, { name: 'write_execute', ...tags });
            if (ex.status !== 200) throw new Error(`execute ${database} ${operation}: ${errorOf(ex)}`);
            const durationMs = ex.timings.duration;
            executeTrend.add(durationMs, tags);

            // nicht gemessen
            const ver = post(`${base}/verify`, { ...step, affected: ex.json('affected') }, { name: 'write_verify' });
            const ok = check(ver, { 'verify ok': (r) => r.status === 200 });
            if (!ok) throw new Error(`verify ${database} ${operation} scale=${scale}: ${errorOf(ver)}`);

            const m = {
              id: state.measurements.length + 1, operation, database, scale, repetition, warmup,
              durationMs, records: ver.json('records'), storageBytes: ver.json('storageBytes'),
              httpBaselineMs: ping.timings.duration, startedAt,
            };
            state.measurements.push(m);
            state.completedSteps = state.measurements.length;
            console.log(`[${state.completedSteps}/${run.totalSteps}] ${operation} ${database} scale=${scale} `
              + `${warmup ? 'warmup' : 'rep'} ${repetition}: ${durationMs.toFixed(3)} ms (${m.records} datensätze)`);
            push();
          }
        }
      }
    }
    state.status = 'FINISHED';
  } catch (e) {
    // bis dahin gemessene werte bleiben erhalten + werden ausgewertet
    state.status = 'FAILED';
    state.error = String(e.message || e);
    console.error(`write benchmark ${run.id} FAILED: ${state.error}`);
  } finally {
    post(`${base}/finish`, { databases: config.databases }, { name: 'write_finish' });
  }

  const summaries = summarize(state.measurements);
  summaries.forEach((s) => console.log(
    `${s.operation} ${s.database} scale=${s.scale}: mean ${s.meanMs.toFixed(3)} ms, median ${s.medianMs.toFixed(3)} ms (n=${s.n})`));
  const baseline = baselines.length > 0 ? stats(baselines) : null;
  if (baseline) {
    console.log(`http baseline (leerer request): mean ${baseline.meanMs.toFixed(3)} ms, median ${baseline.medianMs.toFixed(3)} ms`);
  }

  const files = { measurementsCsv: measurementsCsv(state.measurements), summaryCsv: summaryCsv(summaries) };
  const final = { finishedAt: new Date().toISOString(), summaries, baseline };
  push({ ...final, ...files });

  return {
    report: { ...run, ...state, ...final },
    ...files,
  };
}
