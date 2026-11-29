<script setup lang="ts">
import { reactive } from 'vue'
import type { CustomerDocument } from '../api'

// formular für insert (doc = null) und update (doc = bestehendes dokument).
// bearbeitet werden nur die einfachen felder + adresse; billings und bestellungen
// bleiben beim update unverändert erhalten (PUT ersetzt das ganze dokument).

const props = defineProps<{ doc: CustomerDocument | null }>()
const emit = defineEmits<{
  save: [doc: Omit<CustomerDocument, '_id'> & { _id?: number }]
  cancel: []
}>()

const PERMISSIONS = ['Customer', 'Employee', 'Admin']

const form = reactive({
  nickname: props.doc?.nickname ?? '',
  email: props.doc?.email ?? '',
  firstName: props.doc?.firstName ?? '',
  lastName: props.doc?.lastName ?? '',
  permission: props.doc?.permission ?? 'Customer',
  street: props.doc?.address?.street ?? '',
  city: props.doc?.address?.city ?? '',
  zipCode: props.doc?.address?.zipCode ?? '',
  country: props.doc?.address?.country ?? 'Austria',
})

function submit() {
  const { street, city, zipCode, country, ...fields } = form
  emit('save', {
    // bestehendes dokument als basis -> _id, billings, bestellungen bleiben erhalten
    ...(props.doc ?? { billingInformation: [], orderPlacements: [] }),
    ...fields,
    address: { street, city, zipCode, country },
  })
}
</script>

<template>
  <form class="item-form" @submit.prevent="submit">
    <label>Nickname <input v-model.trim="form.nickname" type="text" required /></label>
    <label>E-Mail <input v-model.trim="form.email" type="email" required /></label>
    <label>Vorname <input v-model.trim="form.firstName" type="text" required /></label>
    <label>Nachname <input v-model.trim="form.lastName" type="text" required /></label>
    <label>
      Rolle
      <select v-model="form.permission">
        <option v-for="p in PERMISSIONS" :key="p" :value="p">{{ p }}</option>
      </select>
    </label>
    <label>Straße <input v-model.trim="form.street" type="text" /></label>
    <label>PLZ <input v-model.trim="form.zipCode" type="text" /></label>
    <label>Stadt <input v-model.trim="form.city" type="text" required /></label>
    <label>Land <input v-model.trim="form.country" type="text" /></label>
    <div class="form-actions">
      <button type="submit">{{ doc ? 'Speichern (Update)' : 'Anlegen (Insert)' }}</button>
      <button type="button" class="secondary" @click="emit('cancel')">Abbrechen</button>
    </div>
  </form>
</template>
