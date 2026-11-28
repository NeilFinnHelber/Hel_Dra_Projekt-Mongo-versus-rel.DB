<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { api, type CustomerDocument } from '../api'

// daten der json-db: customers collection in mongodb (embedded modell) über /items

const LIMITS = [10, 25, 100, 500]

const limit = ref(25)
const items = ref<CustomerDocument[]>([])
const selected = ref<CustomerDocument | null>(null)
const searchId = ref<number | null>(null)
const loading = ref(false)
const error = ref<string | null>(null)

async function load() {
  loading.value = true
  try {
    items.value = await api.items(limit.value)
    error.value = null
  } catch (e) {
    error.value = String(e)
  } finally {
    loading.value = false
  }
}

/** einzelnes dokument direkt per _id holen (GET /items/{id}) */
async function show(id: number) {
  try {
    selected.value = await api.item(id)
    error.value = null
  } catch (e) {
    selected.value = null
    error.value = String(e).includes('HTTP 404') ? `Kein Dokument mit _id ${id}.` : String(e)
  }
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
      <button type="button" :disabled="loading" @click="load">{{ loading ? 'Lädt …' : 'Neu laden' }}</button>
      <form class="inline" @submit.prevent="searchId !== null && show(searchId)">
        <label>
          _id
          <input v-model.number="searchId" type="number" min="1" placeholder="z. B. 1" />
        </label>
        <button type="submit" :disabled="searchId === null">Anzeigen</button>
      </form>
    </div>
    <p v-if="error" class="error">{{ error }}</p>
    <p v-else-if="!loading && items.length === 0" class="hint">Keine Dokumente in der Collection.</p>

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
            @click="selected = doc"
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
    <h2>Dokument _id {{ selected._id }} – {{ selected.firstName }} {{ selected.lastName }}</h2>
    <p class="hint">
      Komplettes Dokument wie in MongoDB gespeichert: Adresse, Billings und Bestellungen sind eingebettet,
      jede Bestellung enthält den Store inklusive des ganzen Film-/Serienkatalogs.
    </p>
    <pre class="json">{{ JSON.stringify(selected, null, 2) }}</pre>
  </section>
</template>
