# Frontend (Issue #17)

Vue 3 + TypeScript + Vite. Spricht die bestehende Backend-API an (#18):
`/tests/run`, `/tests/compare`, `/tests/results` (Benchmark) und `/items` (MongoDB-Daten).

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
