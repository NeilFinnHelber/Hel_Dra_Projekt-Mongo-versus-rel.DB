import { ref } from 'vue'

// aktiver tab, geteilt zwischen app.vue (navigation) und den test-karten
// (nach "test starten" automatisch zu den ergebnissen wechseln).
// der tab steht im url hash (#results, #data), reload/link behalten ihn.

export type Tab = 'tests' | 'data' | 'results'

const fromHash = (): Tab =>
  location.hash === '#data' ? 'data' : location.hash === '#results' ? 'results' : 'tests'

export const activeTab = ref<Tab>(fromHash())
