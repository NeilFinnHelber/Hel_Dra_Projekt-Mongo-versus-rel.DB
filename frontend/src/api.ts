// dünner client für die bestehende backend api (#18)
// pfade sind relativ, der vite dev server leitet /tests und /items ans backend weiter

/**
 * mongo-schema = mongo embedded mit aktivem json-schema validator (nur im write benchmark)
 * *-cloud = gleiche modelle auf der cloud datenbank (mongodb atlas), nur wenn das backend eine hat
 */
export type Database = 'rel' | 'mongo' | 'mongo-schema' | 'mongo-ref' | 'mongo-cloud' | 'mongo-ref-cloud'

export const CLOUD_DATABASES: Database[] = ['mongo-cloud', 'mongo-ref-cloud']

/** anzeigenamen der datenbanken */
export const DATABASE_LABELS: Record<Database, string> = {
  rel: 'rel',
  mongo: 'mongo',
  'mongo-schema': 'mongo mit Schema',
  'mongo-ref': 'mongo-ref',
  'mongo-cloud': 'mongo (Cloud)',
  'mongo-ref-cloud': 'mongo-ref (Cloud)',
}

/** anzeigename, unbekannte schlüssel unverändert */
export function dbLabel(db: string): string {
  return DATABASE_LABELS[db as Database] ?? db
}

/** BenchmarkResult aus GET /tests/results (BenchmarkRunner) */
export interface BenchmarkResult {
  id: number
  type: 'run' | 'compare'
  database: string
  scale: number
  indexVariant: boolean
  status: 'RUNNING' | 'FINISHED' | 'FAILED'
  startedAt: string
  finishedAt: string | null
  error: string | null
  insertedCount: number
  /** operation -> ms, bei compare mit prefix: "rel.findAllMs", "mongo.findAllMs", ... */
  durationsMs: Record<string, number>
  variantMatches: Record<string, boolean>
  countsMatch: boolean | null
}

/** schreib-operationen des write benchmarks (filter = häufigste stadt im datensatz);
 *  insert-one = datensatz für datensatz statt batch (insertOne vs. insertMany) */
export type Operation = 'insert' | 'insert-one' | 'update-filter' | 'update-all' | 'delete-filter'

/** config eines write-laufs (von k6 über POST /tests/write/runs gemeldet) */
export interface WriteConfig {
  operations?: Operation[]
  databases?: Database[]
  scales?: number[]
  repetitions?: number
  warmups?: number
}

/** statistik pro datenbank + skalierung (ohne warmups) */
export interface WriteSummary {
  operation: Operation
  database: Database
  scale: number
  n: number
  meanMs: number
  medianMs: number
  minMs: number
  maxMs: number
  stddevMs: number
  records: number
  recordsPerSecond: number
  /** speicherbedarf des datensatzes in bytes (nur bei insert-messungen gesetzt) */
  storageBytes: number | null
}

/** write-lauf aus GET /tests/write/{id}; gemessen und ausgewertet von k6 (k6/write.js) */
export interface WriteReport {
  id: number
  startedAt: string
  finishedAt?: string
  /** ABORTED = k6 abgebrochen (strg+c) oder seit 15 min keine meldung */
  status: 'RUNNING' | 'FINISHED' | 'FAILED' | 'ABORTED'
  error: string | null
  config: Required<WriteConfig> & { seed: number; chunkSize: number }
  completedSteps: number
  totalSteps: number
  environment: Record<string, string>
  summaries: WriteSummary[]
  /** dauer eines leeren requests (http anteil jeder messung), erst am ende des laufs gesetzt */
  baseline?: { n: number; meanMs: number; medianMs: number; minMs: number; maxMs: number } | null
}

/** GET /tests/write/k6: vom backend gestarteter k6 prozess (write benchmark aus dem frontend) */
export interface K6Status {
  /** k6 im backend vorhanden (nur im app-container) */
  available: boolean
  running: boolean
  startedAt: string | null
  finishedAt: string | null
  exitCode: number | null
  error: string | null
  config: (Required<WriteConfig> & { seed: number; chunkSize: number }) | null
  /** letzte zeilen der k6 ausgabe */
  log: string[]
}

/** ergebnis von POST /tests/schema: gültiges dokument angenommen, ungültige abgelehnt? */
export interface SchemaCheckResult {
  schemaActiveOnCustomers: boolean
  allPassed: boolean
  cases: {
    name: string
    description: string
    expectRejected: boolean
    rejected: boolean
    passed: boolean
    message: string
  }[]
}

/** CustomerDocument aus /items (MongoDB, embedded modell); verschachtelte teile nur grob typisiert */
export interface CustomerDocument {
  _id: number
  nickname: string
  email: string
  firstName: string
  lastName: string
  permission: string
  address: { street: string; city: string; zipCode: string; country: string } | null
  billingInformation: unknown[] | null
  orderPlacements: unknown[] | null
}

async function request<T>(method: string, path: string, body?: unknown): Promise<T> {
  const res = await fetch(path, {
    method,
    headers: body === undefined ? undefined : { 'Content-Type': 'application/json' },
    body: body === undefined ? undefined : JSON.stringify(body),
  })
  if (!res.ok) {
    throw new Error(`${method} ${path}: HTTP ${res.status} ${await res.text()}`)
  }
  return (res.status === 204 ? undefined : await res.json()) as T
}

export const api = {
  /** ein db, alle operationen (insert, 4 finds, 2 updates, delete) */
  startRun: (database: Database, scale: number, index: boolean) =>
    request<BenchmarkResult>('POST', '/tests/run', { database, scale, index }),

  /**
   * alle drei dbs mit demselben datensatz, finds + aggregation, ein lauf pro skalierung.
   * index undefined -> backend führt beide varianten (ohne + mit index) nacheinander aus
   */
  startCompare: (scales: number[], index?: boolean) =>
    request<BenchmarkResult[]>('POST', '/tests/compare', { scales, index }),

  results: () => request<BenchmarkResult[]>('GET', '/tests/results'),

  writeReport: (id: number) => request<WriteReport>('GET', `/tests/write/${id}`),

  /** json-schema der customers collection */
  schema: () => request<Record<string, unknown>>('GET', '/tests/schema'),

  /** prüft auf einer temporären collection, ob mongodb ungültige dokumente ablehnt */
  schemaCheck: () => request<SchemaCheckResult>('POST', '/tests/schema'),

  /** write benchmark mit k6 starten: das backend ruft k6 auf, k6 misst und meldet den lauf (writeReports) */
  startK6: (config: WriteConfig) => request<K6Status>('POST', '/tests/write/k6', config),

  k6Status: () => request<K6Status>('GET', '/tests/write/k6'),

  /** alle write-läufe, die k6 seit dem backend start gemeldet hat (neueste zuerst) */
  writeReports: () => request<WriteReport[]>('GET', '/tests/write'),

  /**
   * gibt es /tests/write? (nur wenn das backend mit app.testdata.endpoint-enabled=true läuft,
   * z. b. im app-container); fehlt der endpoint -> 404
   */
  writeAvailable: async () => (await fetch('/tests/write/ping')).ok,
  /** cloud datenbank im backend konfiguriert? fehler -> false */
  cloudAvailable: async () => {
    try {
      return (await request<{ available: boolean }>('GET', '/tests/write/cloud')).available
    } catch {
      return false
    }
  },

  /** erste `limit` dokumente der customers collection */
  items: (limit: number) => request<CustomerDocument[]>('GET', `/items?limit=${limit}`),

  item: (id: number) => request<CustomerDocument>('GET', `/items/${id}`),

  /** insert, ohne _id vergibt das backend die nächste freie id */
  createItem: (doc: Omit<CustomerDocument, '_id'>) => request<CustomerDocument>('POST', '/items', doc),

  /** ersetzt das komplette dokument (eingebettete teile mitschicken, sonst sind sie weg) */
  updateItem: (doc: CustomerDocument) => request<CustomerDocument>('PUT', `/items/${doc._id}`, doc),

  deleteItem: (id: number) => request<void>('DELETE', `/items/${id}`),
}

// ---------- postgresql: kunden über die bestehende rest api ----------

/** kunde aus /api/v1.0.0/customers (postgresql, tabelle customer + anzahl billings/bestellungen) */
export interface RelCustomer {
  id: number
  firstName: string
  lastName: string
  email: string
  nickname: string
  permission: string | null
  street: string | null
  city: string | null
  zipCode: string | null
  country: string | null
  billingCount: number | null
  orderCount: number | null
}

/** felder für insert / update */
export type RelCustomerInput = Omit<RelCustomer, 'id' | 'billingCount' | 'orderCount'>

const CUSTOMERS = '/api/v1.0.0/customers'

/** hateoas links für die anzeige entfernen */
function withoutLinks(c: RelCustomer & { _links?: unknown }): RelCustomer {
  const { _links, ...rest } = c
  void _links
  return rest
}

// schreibende aufrufe brauchen einen login (admin/employee). das backend nutzt form-login mit
// session cookie; die testbenutzer sind in config/SecurityConfig fest hinterlegt.
let loggedIn = false

async function login() {
  await fetch('/login', {
    method: 'POST',
    body: new URLSearchParams({ username: 'admin', password: 'admin' }),
    redirect: 'manual',
  })
  loggedIn = true
}

/** wie request(), aber mit login. nicht angemeldet = redirect auf /login -> einmal anmelden und wiederholen */
async function authed<T>(method: string, path: string, body?: unknown): Promise<T> {
  for (let attempt = 0; attempt < 2; attempt++) {
    if (!loggedIn) {
      await login()
    }
    const res = await fetch(path, {
      method,
      redirect: 'manual',
      headers: body === undefined ? undefined : { 'Content-Type': 'application/json' },
      body: body === undefined ? undefined : JSON.stringify(body),
    })
    if (res.type === 'opaqueredirect') {
      loggedIn = false
      continue
    }
    if (!res.ok) {
      throw new Error(`${method} ${path}: HTTP ${res.status} ${await res.text()}`)
    }
    return (res.status === 204 ? undefined : await res.json()) as T
  }
  throw new Error('Anmeldung am Backend fehlgeschlagen.')
}

export const relApi = {
  customers: async (limit: number) => {
    const page = await request<{ _embedded?: { customerDTOList: RelCustomer[] } }>(
      'GET',
      `${CUSTOMERS}?size=${limit}&sort=id`,
    )
    return (page._embedded?.customerDTOList ?? []).map(withoutLinks)
  },
  customer: async (id: number) => withoutLinks(await request<RelCustomer>('GET', `${CUSTOMERS}/${id}`)),
  create: async (c: RelCustomerInput) => withoutLinks(await authed<RelCustomer>('POST', CUSTOMERS, c)),
  /** PATCH ändert nur die kundenzeile, billings und bestellungen bleiben unberührt */
  update: async (id: number, c: RelCustomerInput) =>
    withoutLinks(await authed<RelCustomer>('PATCH', `${CUSTOMERS}/${id}`, c)),
  /** HTTP 409 = kunde hat noch bestellungen (fremdschlüssel) */
  remove: (id: number) => authed<void>('DELETE', `${CUSTOMERS}/${id}`),
}

/** führt einen api aufruf aus und misst die dauer im browser (round trip inkl. http) */
export async function timed<T>(call: () => Promise<T>): Promise<{ value: T; ms: number }> {
  const t0 = performance.now()
  const value = await call()
  return { value, ms: Math.round(performance.now() - t0) }
}
