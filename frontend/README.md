# Frontend (Issue #17)

Vue 3 + TypeScript + Vite. Spricht die bestehende Backend-API an (#18):
`/tests/run`, `/tests/compare`, `/tests/results` (Benchmark) und `/items` (MongoDB-Daten).

## Funktionen

- **Tests** (Tab „Tests“): Vergleich aller drei Datenbanken (`/tests/compare`) oder eine einzelne
  Datenbank mit allen Operationen (`/tests/run`), Skalierungen 100 – 100.000, Variante ohne/mit
  Index oder beide (#14). Läufe laufen asynchron im Backend, die Seite aktualisiert sich bis alle
  fertig sind. Laufzeiten pro Operation und Datenbank, schnellster Wert markiert.
- **Insert-Benchmark (#8)** (Tab „Tests“, unten): `/tests/insert` – kompletter Datensatz in eine leere DB,
  Aufwärmläufe + Wiederholungen, Statistik (Mittelwert, Median, Min, Max, Std.-Abw.) und CSV-Download.
  Nur verfügbar, wenn das Backend im Container läuft (dort ist `APP_TESTDATA_ENDPOINT_ENABLED=true`).
  Die Zeile `insertBatch` im Query-Benchmark ist **nicht** diese Messung.
- **Daten** (Tab „Daten (MongoDB)“): Dokumente der Collection `customers` als Tabelle,
  komplettes eingebettetes Dokument als JSON.
- **CRUD**: Insert, Read (Liste / per `_id`), Update, Delete über `/items`, jeweils mit der im
  Browser gemessenen Dauer. Update ersetzt das ganze Dokument, Billings und Bestellungen bleiben erhalten.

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
