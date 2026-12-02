# Frontend (Issue #17)

Vue 3 + TypeScript + Vite. Spricht die bestehende Backend-API an (#18):
`/tests/run`, `/tests/compare`, `/tests/results` (Benchmark) und `/items` (MongoDB-Daten).

## Funktionen

- **Tests** (Tab „Tests“): Vergleich aller drei Datenbanken (`/tests/compare`) oder eine einzelne
  Datenbank mit allen Operationen (`/tests/run`), Skalierungen 100 – 100.000, Variante ohne/mit
  Index oder beide (#14). Läufe laufen asynchron im Backend, die Seite aktualisiert sich bis alle
  fertig sind. Laufzeiten pro Operation und Datenbank, schnellster Wert markiert.
- **Insert-, Update- und Delete-Benchmark** (drei Karten im Tab „Tests“, eine Komponente `WriteBenchmark.vue`):
  „starten“ lässt das Backend **k6** aufrufen (`POST /tests/write/k6`), gemessen wird in k6 – Insert, Update
  mit/ohne Filter, Delete mit Filter; vor jeder Messung wird die DB neu befüllt, betroffene Datensätze werden
  geprüft. Statistik (Mittelwert, Median, Min, Max, Std.-Abw.), HTTP-Baseline und CSV-Download. Nur verfügbar,
  wenn das Backend im Container läuft (dort sind k6 und `APP_TESTDATA_ENDPOINT_ENABLED=true`). Die Zeile `insertBatch` im Query-Benchmark ist **nicht** diese Messung.
- **Cloud** (MongoDB Atlas): ist im Backend eine Cloud-Datenbank konfiguriert (`GET /tests/write/cloud`),
  erscheinen „mongo (Cloud)“ und „mongo-ref (Cloud)“ in den Benchmark-Karten und bei „Einzelne Datenbank“.
  Einrichtung: `../team-project-wise-wolf-facility-main/docs/cloud.md`.
- **Laufzeiten** (unten im Tab „Tests“): alle Läufe beider Benchmarks in einer Liste, neueste zuerst und
  aufklappbar (`src/runs.ts` lädt und pollt, `RunHistory.vue` zeigt an; weitere Benchmark-Arten = eigener
  Anzeige-Block). Die Läufe liegen nur im Speicher des Backends.
- **Daten** (Tab „Daten“): umschaltbar zwischen **MongoDB** (`/items`, Collection `customers`, komplettes
  eingebettetes Dokument als JSON) und **PostgreSQL** (`/api/v1.0.0/customers`, Tabelle `customer` inkl.
  Anzahl Billings/Bestellungen). Gleiche Spalten auf beiden Seiten.
- **CRUD**: Insert, Read (Liste / per ID), Update, Delete auf der gewählten Datenbank, jeweils mit der im
  Browser gemessenen Dauer. Schreibende PostgreSQL-Aufrufe brauchen einen Login; das Frontend meldet sich
  dafür automatisch mit dem Testbenutzer `admin/admin` an. Kunden mit Bestellungen lassen sich in
  PostgreSQL nicht löschen (Fremdschlüssel, HTTP 409).

## Starten

Voraussetzung: Backend läuft auf `http://localhost:8080`, z. B.

```bash
cd ../team-project-wise-wolf-facility-main
docker compose up -d          # postgres, mongo, app
```

Dann:

```bash
npm install
npm run dev                   # http://localhost:5173
```

Der Vite-Dev-Server leitet `/tests` und `/items` an das Backend weiter, es ist keine
URL-Konfiguration nötig. Anderes Backend: `API_TARGET=http://host:port npm run dev`
(PowerShell: `$env:API_TARGET="http://host:port"; npm run dev`).

`npm run build` prüft die Typen und baut nach `dist/`.
