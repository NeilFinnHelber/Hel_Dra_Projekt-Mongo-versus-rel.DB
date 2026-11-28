// dünner client für die bestehende backend api (#18)
// pfade sind relativ, der vite dev server leitet /tests und /items ans backend weiter

export type Database = 'rel' | 'mongo' | 'mongo-ref'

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

  /** erste `limit` dokumente der customers collection */
  items: (limit: number) => request<CustomerDocument[]>('GET', `/items?limit=${limit}`),

  item: (id: number) => request<CustomerDocument>('GET', `/items/${id}`),

  /** insert, ohne _id vergibt das backend die nächste freie id */
  createItem: (doc: Omit<CustomerDocument, '_id'>) => request<CustomerDocument>('POST', '/items', doc),

  /** ersetzt das komplette dokument (eingebettete teile mitschicken, sonst sind sie weg) */
  updateItem: (doc: CustomerDocument) => request<CustomerDocument>('PUT', `/items/${doc._id}`, doc),

  deleteItem: (id: number) => request<void>('DELETE', `/items/${id}`),
}

/** führt einen api aufruf aus und misst die dauer im browser (round trip inkl. http) */
export async function timed<T>(call: () => Promise<T>): Promise<{ value: T; ms: number }> {
  const t0 = performance.now()
  const value = await call()
  return { value, ms: Math.round(performance.now() - t0) }
}
