<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { api, timed, type CustomerDocument } from '../api'
import ItemForm from './ItemForm.vue'

// daten der json-db: customers collection in mongodb (embedded modell) über /items
// crud: insert (POST), read (GET liste / GET per _id), update (PUT), delete (DELETE)

const LIMITS = [10, 25, 100, 500]

const limit = ref(25)
const items = ref<CustomerDocument[]>([])
const selected = ref<CustomerDocument | null>(null)
const searchId = ref<number | null>(null)
const loading = ref(false)
const error = ref<string | null>(null)
/** letzte operation mit dauer im browser, z. b. "Insert: _id 1001 angelegt (12 ms)" */
const lastOp = ref<string | null>(null)
/** formular: 'new' = insert, 'edit' = update des ausgewählten dokuments */
const formMode = ref<'new' | 'edit' | null>(null)

async function run(action: () => Promise<string>) {
  try {
    lastOp.value = await action()
    error.value = null
  } catch (e) {
    error.value = String(e).includes('HTTP 404') ? 'Dokument nicht gefunden (HTTP 404).' : String(e)
  }
}

/** read: liste (GET /items?limit=n) */
function load() {
  loading.value = true
  return run(async () => {
    const { value, ms } = await timed(() => api.items(limit.value))
    items.value = value
    return `Read: ${value.length} Dokumente geladen (${ms} ms)`
  }).finally(() => (loading.value = false))
}

/** read: einzelnes dokument (GET /items/{id}) */
function show(id: number) {
  formMode.value = null
  return run(async () => {
    selected.value = null
    const { value, ms } = await timed(() => api.item(id))
    selected.value = value
    return `Read: _id ${id} geladen (${ms} ms)`
  })
}

function select(doc: CustomerDocument) {
  selected.value = doc
  formMode.value = null
}

/** insert (POST) oder update (PUT), je nach formular */
function save(doc: Omit<CustomerDocument, '_id'> & { _id?: number }) {
  return run(async () => {
    const isUpdate = formMode.value === 'edit' && doc._id !== undefined
    const { value, ms } = await timed(() =>
      isUpdate ? api.updateItem(doc as CustomerDocument) : api.createItem(doc),
    )
    selected.value = value
    formMode.value = null
    await refreshList()
    return isUpdate ? `Update: _id ${value._id} gespeichert (${ms} ms)` : `Insert: _id ${value._id} angelegt (${ms} ms)`
  })
}

/** delete (DELETE /items/{id}) */
function remove(doc: CustomerDocument) {
  if (!confirm(`Dokument _id ${doc._id} (${doc.firstName} ${doc.lastName}) wirklich löschen?`)) {
    return
  }
  return run(async () => {
    const { ms } = await timed(() => api.deleteItem(doc._id))
    selected.value = null
    formMode.value = null
    await refreshList()
    return `Delete: _id ${doc._id} gelöscht (${ms} ms)`
  })
}

/** liste nach insert/update/delete neu laden, ohne die meldung der operation zu überschreiben */
async function refreshList() {
  items.value = await api.items(limit.value)
}

function count(list: unknown[] | null) {
  return list?.length ?? 0
}

onMounted(load)
</script>

<template>
  <section class="card">
    <h2>Daten der JSON-DB (MongoDB, Collection <code>customers</code>)</h2>
    <div class="controls">
      <label>
        Anzahl
        <select v-model="limit" @change="load">
          <option v-for="l in LIMITS" :key="l" :value="l">{{ l }}</option>
        </select>
      </label>
      <button type="button" :disabled="loading" @click="load">{{ loading ? 'Lädt …' : 'Neu laden (Read)' }}</button>
      <form class="inline" @submit.prevent="searchId !== null && show(searchId)">
        <label>
          _id
          <input v-model.number="searchId" type="number" min="1" placeholder="z. B. 1" />
        </label>
        <button type="submit" :disabled="searchId === null">Anzeigen (Read)</button>
      </form>
      <button type="button" @click="formMode = 'new'">Neues Dokument (Insert)</button>
    </div>
    <p v-if="error" class="error">{{ error }}</p>
    <p v-else-if="lastOp" class="ok">{{ lastOp }}</p>

    <div v-if="formMode === 'new'" class="form-panel">
      <h3>Neues Dokument</h3>
      <p class="hint">Die _id vergibt das Backend. Billings und Bestellungen sind beim neuen Dokument leer.</p>
      <ItemForm :doc="null" @save="save" @cancel="formMode = null" />
    </div>

    <p v-if="!loading && items.length === 0" class="hint">Keine Dokumente in der Collection.</p>
    <div v-if="items.length > 0" class="scroll">
      <table class="clickable">
        <thead>
          <tr>
            <th class="num">_id</th>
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
            v-for="doc in items"
            :key="doc._id"
            :class="{ selected: selected?._id === doc._id }"
            @click="select(doc)"
          >
            <td class="num">{{ doc._id }}</td>
            <td>{{ doc.nickname }}</td>
            <td>{{ doc.firstName }} {{ doc.lastName }}</td>
            <td>{{ doc.email }}</td>
            <td>{{ doc.address?.city }}</td>
            <td>{{ doc.permission }}</td>
            <td class="num">{{ count(doc.billingInformation) }}</td>
            <td class="num">{{ count(doc.orderPlacements) }}</td>
          </tr>
        </tbody>
      </table>
    </div>
  </section>

  <section v-if="selected" class="card">
    <div class="detail-header">
      <h2>Dokument _id {{ selected._id }} – {{ selected.firstName }} {{ selected.lastName }}</h2>
      <div class="form-actions">
        <button type="button" @click="formMode = 'edit'">Bearbeiten (Update)</button>
        <button type="button" class="danger" @click="remove(selected)">Löschen (Delete)</button>
      </div>
    </div>

    <div v-if="formMode === 'edit'" class="form-panel">
      <p class="hint">Billings und Bestellungen bleiben unverändert, das Dokument wird komplett ersetzt (PUT).</p>
      <ItemForm :key="selected._id" :doc="selected" @save="save" @cancel="formMode = null" />
    </div>

    <p class="hint">
      Komplettes Dokument wie in MongoDB gespeichert: Adresse, Billings und Bestellungen sind eingebettet,
      jede Bestellung enthält den Store inklusive des ganzen Film-/Serienkatalogs.
    </p>
    <pre class="json">{{ JSON.stringify(selected, null, 2) }}</pre>
  </section>
</template>
