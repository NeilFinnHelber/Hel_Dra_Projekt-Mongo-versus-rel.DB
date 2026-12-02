# Cloud-Datenbank (MongoDB Atlas)

Die Benchmarks laufen zusätzlich gegen eine MongoDB in der Cloud (**MongoDB Atlas, Free Tier**).
Die App bleibt lokal im Docker-Container, nur die Datenbank liegt in der Cloud:

```
lokal:  App (Docker, eigener PC) → MongoDB (Docker, eigener PC)
Cloud:  App (Docker, eigener PC) → MongoDB Atlas (Rechenzentrum Frankfurt) – über das Internet
```

Nur MongoDB läuft in der Cloud, PostgreSQL bleibt lokal (Atlas ist der in der Angabe genannte Dienst;
ein zweiter Cloud-Anbieter für PostgreSQL hätte andere Hardware und wäre nicht vergleichbar).
Ergebnisse und Interpretation: [`auswertung.md`](auswertung.md#7-lokal-vs-cloud).

## Einrichten

1. **Cluster anlegen** (cloud.mongodb.com): Tarif **Free**, Region **AWS Frankfurt (eu-central-1)**.
2. **Datenbankbenutzer** (*Security → Database Access*): Rolle „Read and write to any database“.
3. **IP-Freigabe** (*Security → Network Access*): „Add current IP address“. Die App im Container geht über
   die normale Internetverbindung des PCs hinaus, die eigene IP reicht. Ändert sie sich, schlägt die
   Verbindung fehl → neue IP dort eintragen.
4. **Connection-String** (*Connect → Drivers*) in eine Datei `atlas-credentials.env` im Ordner
   `team-project-wise-wolf-facility-main/` schreiben:

   ```
   MONGODB_URI=mongodb+srv://USER:PASSWORT@cluster0.xxxxx.mongodb.net/
   ```

   Die Datei ist über `*.env` in `.gitignore` ausgeschlossen – **Zugangsdaten kommen nie ins Repo**.
5. App neu starten: `docker compose up -d --build app`.

`docker-compose.yml` lädt die Datei optional (`env_file`, `required: false`); in der App landet der Wert über
`app.mongodb.cloud.uri=${MONGODB_URI:}` (`application.properties`). Fehlt die Datei, gibt es einfach keine
Cloud-Ziele. Prüfen: `GET /tests/write/cloud` → `{"available": true}`.

## Benutzen

Zwei zusätzliche Ziele, **gleicher Code und gleiche Tests** wie lokal, nur eine andere `MongoDatabase`
(`nosql/CloudMongo`):

| Ziel | Modell |
|---|---|
| `mongo-cloud` | embedded (wie `mongo`) |
| `mongo-ref-cloud` | referenziert (wie `mongo-ref`) |

- **Write-Benchmark** (Insert/Update/Delete): im Frontend in den Karten auswählbar, sobald eine Cloud
  konfiguriert ist; mit k6 z. B. `DATABASES=mongo,mongo-cloud`.
- **Query-Benchmark** (Finds, Aggregation): Frontend → „Einzelne Datenbank“ → „mongo (Cloud)“ bzw.
  `POST /tests/run {"database": "mongo-cloud", "scale": 1000}`. Einzelläufe messen dafür jetzt auch die
  Aggregation (`aggregationMs`), wie der Vergleichslauf.

Die Cloud-Datenbank gehört nur dem Benchmark: vor jeder Messung wird dort **alles** gelöscht, auch das jeweils
andere Modell, damit nie zwei Datensätze gleichzeitig Platz belegen. Die Host-Allowlist
(`app.testdata.allowed-hosts`) gilt nur für die lokalen Datenbanken.

## Grenzen des Free Tiers

Laut [Atlas Free Cluster Limits](https://www.mongodb.com/docs/atlas/reference/free-shared-limitations/):

| Grenze | Wert | Folge für den Benchmark |
|---|---|---|
| Speicher | **512 MB**, gezählt wird die **unkomprimierte** Größe (`dataSize + indexSize`, [FAQ Storage](https://www.mongodb.com/docs/atlas/reference/faq/storage/)) | embedded: ~6 KB pro Kunde → 100.000 Kunden ≈ 600 MB passen **nicht**; größte Skalierung **50.000** (~300 MB). Referenziert: ~1,1 KB pro Kunde → 100.000 ≈ 110 MB würden passen, wegen der Insert-Drosselung (~25 min pro Insert) aber ebenfalls 50.000. |
| Datenübertragung | 10 GB rein / 10 GB raus pro 7 Tage | jede Update-/Delete-Messung fügt vorher den ganzen Datensatz neu ein → große Skalierungen nur mit 3 Wiederholungen ohne Aufwärmlauf |
| Operationen | 100 pro Sekunde (Lesen + Schreiben), darüber wird gedrosselt | **gemessen:** Inserts laufen mit nur ~250–500 Dokumenten pro Sekunde, egal wie groß die Batches sind (die Drosselung zählt offenbar Dokumente, nicht Befehle). `updateMany`/`deleteMany` sind nicht betroffen. Folge: `mongo-ref` (7–8 Dokumente pro Kunde) braucht für 10.000 Kunden mehrere Minuten pro Insert; `insert-one` ist in der Cloud nicht sinnvoll messbar. |
| Topologie | Replica Set mit 3 Knoten, MongoDB 8.0 | Schreiben wartet standardmäßig auf die Mehrheit (`w:majority`), lokal auf einen Standalone-Server (`w:1`) |

Gemessene Werte zu Größe und Latenz stehen in jeder Ergebnis-JSON unter `environment`
(`cloudMongoVersion`, `cloudMongoTopology`, `cloudMongoWriteConcernServerDefault`, `cloudPingMedianMs`).
