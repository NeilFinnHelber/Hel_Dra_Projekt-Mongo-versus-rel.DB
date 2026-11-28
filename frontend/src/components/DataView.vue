<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { api, relApi, timed, type CustomerDocument, type RelCustomer, type RelCustomerInput } from '../api'
import ItemForm from './ItemForm.vue'

// daten anzeigen + crud, umschaltbar zwischen
//   mongo: customers collection (embedded dokument) über /items
//   rel:   tabelle customer in postgresql über /api/v1.0.0/customers
// beide werden auf dieselbe zeilenform gebracht, damit tabelle und formular gleich bleiben

type Db = 'mongo' | 'rel'

/** eine zeile in der tabelle; bei rel kommen die anzahlen aus der api, raw = original für die detailansicht */
type Row = CustomerDocument & { billingCount?: number | null; orderCount?: number | null; raw?: RelCustomer }

const LIMITS = [10, 25, 100, 500]

const db = ref<Db>('mongo')
const limit = ref(25)
const items = ref<Row[]>([])
const selected = ref<Row | null>(null)
const searchId = ref<number | null>(null)
const loading = ref(false)
const error = ref<string | null>(null)
/** letzte operation mit dauer im browser, z. b. "Insert: _id 1001 angelegt (12 ms)" */
const lastOp = ref<string | null>(null)
/** formular: 'new' = insert, 'edit' = update des ausgewählten eintrags */
const formMode = ref<'new' | 'edit' | null>(null)

const idLabel = computed(() => (db.value === 'mongo' ? '_id' : 'ID'))
const noun = computed(() => (db.value === 'mongo' ? 'Dokument' : 'Kunde'))

function fromRel(c: RelCustomer): Row {
  return {
    _id: c.id,
    nickname: c.nickname,
    email: c.email,
    firstName: c.firstName,
    lastName: c.lastName,
    permission: c.permission ?? '',
    address: { street: c.street ?? '', city: c.city ?? '', zipCode: c.zipCode ?? '', country: c.country ?? '' },
    billingInformation: null,
    orderPlacements: null,
    billingCount: c.billingCount,
    orderCount: c.orderCount,
    raw: c,
  }
}

function toRel(doc: Omit<CustomerDocument, '_id'>): RelCustomerInput {
  return {
    firstName: doc.firstName,
    lastName: doc.lastName,
    email: doc.email,
    nickname: doc.nickname,
    permission: doc.permission || null,
    street: doc.address?.street || null,
    city: doc.address?.city || null,
    zipCode: doc.address?.zipCode || null,
    country: doc.address?.country || null,
  }
}

async function fetchList(): Promise<Row[]> {
  return db.value === 'mongo' ? api.items(limit.value) : (await relApi.customers(limit.value)).map(fromRel)
}

async function fetchOne(id: number): Promise<Row> {
  return db.value === 'mongo' ? api.item(id) : fromRel(await relApi.customer(id))
}

async function run(action: () => Promise<string>) {
  try {
    lastOp.value = await action()
    error.value = null
  } catch (e) {
    const msg = String(e)
    error.value = msg.includes('JSON-Schema')
      ? 'Abgelehnt: das Dokument verletzt das JSON-Schema der Collection customers.'
      : msg.includes('HTTP 404')
      ? `${noun.value} nicht gefunden (HTTP 404).`
      : msg.includes('HTTP 409')
        ? 'Kunde hat noch Bestellungen und kann nicht gelöscht werden.'
        : msg
  }
}

/** read: liste */
function load() {
  loading.value = true
  return run(async () => {
    const { value, ms } = await timed(fetchList)
    items.value = value
    return `Read: ${value.length} Einträge geladen (${ms} ms)`
  }).finally(() => (loading.value = false))
}

/** read: einzelner eintrag per id */
function show(id: number) {
  formMode.value = null
  return run(async () => {
    selected.value = null
    const { value, ms } = await timed(() => fetchOne(id))
    selected.value = value
    return `Read: ${idLabel.value} ${id} geladen (${ms} ms)`
  })
}

function select(row: Row) {
  selected.value = row
  formMode.value = null
}

function switchDb(next: Db) {
  if (next === db.value) return
  db.value = next
  selected.value = null
  formMode.value = null
  lastOp.value = null
  load()
}

/** insert oder update, je nach formular */
function save(doc: Omit<CustomerDocument, '_id'> & { _id?: number }) {
  return run(async () => {
    const isUpdate = formMode.value === 'edit' && doc._id !== undefined
    let id: number
    let ms: number
    if (db.value === 'mongo') {
      const r = await timed(() => (isUpdate ? api.updateItem(doc as CustomerDocument) : api.createItem(doc)))
      selected.value = r.value
      id = r.value._id
      ms = r.ms
    } else {
      const r = await timed(() => (isUpdate ? relApi.update(doc._id!, toRel(doc)) : relApi.create(toRel(doc))))
      id = r.value.id
      ms = r.ms
      // neu laden, damit auch die anzahl billings/bestellungen stimmt (nicht in der zeit enthalten)
      selected.value = await fetchOne(id)
    }
    formMode.value = null
    await refreshList()
    return isUpdate ? `Update: ${idLabel.value} ${id} gespeichert (${ms} ms)` : `Insert: ${idLabel.value} ${id} angelegt (${ms} ms)`
  })
}

/** delete */
function remove(row: Row) {
  if (!confirm(`${noun.value} ${idLabel.value} ${row._id} (${row.firstName} ${row.lastName}) wirklich löschen?`)) {
    return
  }
  return run(async () => {
    const { ms } = await timed(() => (db.value === 'mongo' ? api.deleteItem(row._id) : relApi.remove(row._id)))
    selected.value = null
    formMode.value = null
    await refreshList()
    return `Delete: ${idLabel.value} ${row._id} gelöscht (${ms} ms)`
  })
}

/** liste nach insert/update/delete neu laden, ohne die meldung der operation zu überschreiben */
async function refreshList() {
  items.value = await fetchList()
}

function billings(row: Row) {
  return row.billingInformation?.length ?? row.billingCount ?? 0
}

function orders(row: Row) {
  return row.orderPlacements?.length ?? row.orderCount ?? 0
}

onMounted(load)
</script>

<template>
  <section class="card">
    <div class="detail-header">
      <h2>Daten</h2>
      <div class="tabs db-switch" role="group" aria-label="Datenbank">
        <button type="button" :class="{ active: db === 'mongo' }" @click="switchDb('mongo')">MongoDB</button>
        <button type="button" :class="{ active: db === 'rel' }" @click="switchDb('rel')">PostgreSQL</button>
      </div>
    </div>
    <div class="toolbar">
      <label>
        Anzahl
        <select v-model="limit" @change="load">
          <option v-for="l in LIMITS" :key="l" :value="l">{{ l }}</option>
        </select>
      </label>
      <button type="button" class="secondary" :disabled="loading" @click="load">{{ loading ? 'Lädt …' : 'Neu laden (Read)' }}</button>
      <form class="inline" @submit.prevent="searchId !== null && show(searchId)">
        <label>
          {{ idLabel }}
          <input v-model.number="searchId" type="number" min="1" placeholder="z. B. 1" />
        </label>
        <button type="submit" class="secondary" :disabled="searchId === null">Anzeigen (Read)</button>
      </form>
      <span class="spacer"></span>
      <button type="button" @click="formMode = 'new'">Neu anlegen (Insert)</button>
    </div>
    <p v-if="error" class="error">{{ error }}</p>
    <p v-else-if="lastOp" class="ok">{{ lastOp }}</p>

    <div v-if="formMode === 'new'" class="form-panel">
      <h3>{{ db === 'mongo' ? 'Neues Dokument' : 'Neuer Kunde' }}</h3>
      <p class="hint">Die {{ idLabel }} wird automatisch vergeben.</p>
      <ItemForm :key="db" :doc="null" @save="save" @cancel="formMode = null" />
    </div>

    <p v-if="!loading && items.length === 0" class="hint empty">Keine Einträge.</p>
    <div v-if="items.length > 0" class="scroll">
      <table class="clickable">
        <thead>
          <tr>
            <th class="num">{{ idLabel }}</th>
            <th>Nickname</th>
            <th>Name</th>
            <th>E-Mail</th>
            <th>Stadt</th>
            <th>Rolle</th>
            <th class="num">Billings</th>
            <th class="num">Bestellungen</th>
          </tr>
        </thead>
        <tbody>
          <tr
            v-for="row in items"
            :key="row._id"
            :class="{ selected: selected?._id === row._id }"
            @click="select(row)"
          >
            <td class="num">{{ row._id }}</td>
            <td>{{ row.nickname }}</td>
            <td>{{ row.firstName }} {{ row.lastName }}</td>
            <td>{{ row.email }}</td>
            <td>{{ row.address?.city }}</td>
            <td>{{ row.permission }}</td>
            <td class="num">{{ billings(row) }}</td>
            <td class="num">{{ orders(row) }}</td>
          </tr>
        </tbody>
      </table>
    </div>
  </section>

  <section v-if="selected" class="card">
    <div class="detail-header">
      <h2>{{ noun }} {{ idLabel }} {{ selected._id }} – {{ selected.firstName }} {{ selected.lastName }}</h2>
      <div class="form-actions">
        <button type="button" @click="formMode = 'edit'">Bearbeiten (Update)</button>
        <button type="button" class="danger" @click="remove(selected)">Löschen (Delete)</button>
      </div>
    </div>

    <div v-if="formMode === 'edit'" class="form-panel">
      <p class="hint">Billings und Bestellungen bleiben unverändert.</p>
      <ItemForm :key="`${db}-${selected._id}`" :doc="selected" @save="save" @cancel="formMode = null" />
    </div>

    <p class="hint">
      {{
        db === 'mongo'
          ? 'Das Dokument, wie es in MongoDB gespeichert ist – alles eingebettet.'
          : 'Die Zeile aus der Tabelle customer – Billings und Bestellungen liegen in eigenen Tabellen.'
      }}
    </p>
    <pre class="json">{{ JSON.stringify(db === 'mongo' ? selected : selected.raw, null, 2) }}</pre>
  </section>
</template>
