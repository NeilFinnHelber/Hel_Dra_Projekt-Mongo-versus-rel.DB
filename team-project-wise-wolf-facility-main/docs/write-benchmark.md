# Write-Benchmark (Insert #8, Update/Delete #10)

Misst die schreibenden Operationen für **PostgreSQL** (`rel`), **MongoDB embedded** (`mongo`) und
**MongoDB referenziert** (`mongo-ref`), jeweils mit 100 / 1.000 / 100.000 Kunden und mehreren Wiederholungen:

| Operation | Was gemessen wird | betroffene Datensätze |
|-----------|-------------------|-----------------------|
| `insert`        | kompletten Datensatz in eine leere DB einfügen (Batch: `insertMany` / JDBC-Batch) | alle Kunden |
| `insert-one`    | wie `insert`, aber Datensatz für Datensatz (`insertOne` / einzeiliger JDBC-Insert, eigene Transaktion) | alle Kunden |
| `update-filter` | Nachname aller Kunden der Filter-Stadt ändern | Kunden der Stadt |
| `update-all`    | Nachname aller Kunden ändern | alle Kunden |
| `delete-filter` | Kunden der Filter-Stadt löschen, inkl. Billings, Bestellungen, Placements | Kunden der Stadt |

Filter-Stadt = häufigste Stadt im Datensatz (bei Seed 42: 31 von 100, 346 von 1.000 Kunden).
Gestartet **und gemessen** wird mit **k6** (`MODE=insert` bzw. `MODE=write`): k6 führt die Schleifen aus,
misst jede Operation als HTTP-Aufruf (`res.timings.duration`) und berechnet Statistik und CSV. Die App
führt nur die einzelnen Schritte aus (vorbereiten, Operation, prüfen) und liefert die Testdaten.
Code: `k6/write.js` (Messung, Statistik, Export) und
`src/main/java/at/spengergasse/sj2526pos1javaseed/benchmark/write/` (`WriteOperations`: DB-Schritte).

## Ausführen

Ein Befehl startet alles Nötige und führt k6 aus:

```powershell
docker compose -f docker-compose.yml -f docker-compose.benchmark.yml run --rm k6
```

Mit Parametern (siehe [Parameter](#parameter)):

```powershell
$env:SCALES="100,1000"; $env:REPETITIONS="3"
docker compose -f docker-compose.yml -f docker-compose.benchmark.yml run --rm k6
Remove-Item Env:SCALES, Env:REPETITIONS     # PowerShell behält $env:-Variablen sonst für die Sitzung
```

```bash
SCALES=100,1000 REPETITIONS=3 docker compose -f docker-compose.yml -f docker-compose.benchmark.yml run --rm k6
```

Was dabei passiert (`docker-compose.benchmark.yml`):

1. `postgres` und `mongo` werden gestartet, falls sie nicht laufen.
2. `benchmark-app` startet: der `app`-Service mit freigeschaltetem Test-Endpoint
   (`APP_TESTDATA_ENDPOINT_ENABLED=true`), ohne Seed und ohne veröffentlichten Port.
3. Sobald die App bereit ist (Health-Check), läuft k6 im selben Docker-Netzwerk
   (`grafana/k6:2.4.0`, `MODE=insert` wenn nichts gesetzt ist; `MODE=write` für alle Operationen).
4. Die Ergebnisdateien landen in `./benchmark-results/`.

Auch aus dem Frontend gestartete Läufe landen in `./benchmark-results/` (der Ordner ist in den `app`-Container
gemountet). `app` und `k6` laufen als Host-User (`HOST_UID`/`HOST_GID`, Default `1000:1000`), damit die Dateien
unter Linux dir gehören. Ist deine User-ID eine andere (`id -u`), vor dem Start setzen, z. B.
`export HOST_UID=$(id -u) HOST_GID=$(id -g)`. Unter Docker Desktop (Windows/macOS) spielt das keine Rolle.

Danach läuft `benchmark-app` weiter (nur im Docker-Netzwerk erreichbar); weitere Läufe starten
dadurch sofort. Stoppen mit `docker stop benchmark_app`.
**Nach Code-Änderungen** das Image neu bauen:
`docker compose -f docker-compose.yml -f docker-compose.benchmark.yml build benchmark-app`.

Ein normales `docker compose up` lädt diese Datei nicht, k6 startet also nie automatisch. Beide Benchmark-Services haben zusätzlich das
Profil `benchmark`, laufen also auch bei `up` mit beiden Dateien nicht mit.

Die bestehenden k6-Modi laufen genauso, z. B. `$env:MODE="compare"; $env:SCALES="100,1000,100000"`.

Warum alles im Docker-Netzwerk: unter Docker Desktop (Windows/macOS) läuft jede Verbindung vom Host zu
`localhost:15432` / `localhost:27017` über die Port-Weiterleitung von Docker. Die verzögert kleine
Nachrichten um ~40 ms – je nach Datenbank unterschiedlich stark (siehe
[Messumgebung](#messumgebung-host-vs-docker-netzwerk)). Im Container erreicht die App die DBs direkt.

> **Achtung:** Der Benchmark **leert** die gewählten Datenbanken vor jeder Wiederholung (wie der
> Testdatengenerator, inkl. Seed-Daten). Danach enthält jede DB den Datensatz der letzten Skalierung.
> Die Host-Allowlist `app.testdata.allowed-hosts` wird vor dem ersten Löschen geprüft.
> Nicht gleichzeitig mit `/tests/run`, `/tests/compare` oder `/tests/testdata` starten –
> die Läufe würden sich gegenseitig die Daten löschen und die Zeiten verfälschen.

## Frontend

Im Frontend (`frontend/`, Tab „Tests“, Karten „Insert-“, „Update-“ und „Delete-Benchmark“) Operationen,
Datenbanken, Skalierungen, Wiederholungen und Aufwärmläufe wählen und starten. **Gemessen wird auch dann
von k6:** das Backend startet k6 als eigenen Prozess (`K6Launcher`, `POST /tests/write/k6`; k6 und die
Skripte liegen im `app`-Image, siehe `Dockerfile`), mit denselben Parametern wie über `docker compose`.
Voraussetzung: Backend im Container (`docker compose up -d --build app`). Es läuft immer nur ein k6 gleichzeitig.
Schlägt k6 fehl, zeigt die Karte die letzten Zeilen der k6-Ausgabe.

Unterschied zum Start über `docker compose run … k6`: dort läuft k6 in einem eigenen Container gegen
`benchmark-app` (über das Docker-Netzwerk), aus dem Frontend läuft k6 im `app`-Container gegen `localhost`
und teilt sich dort die CPU mit der App (während der gemessenen Anfrage wartet k6 nur). Jeder Lauf hat
dafür `environment.k6Source` = `frontend` bzw. `cli`; für die Auswertung eine Variante durchgehend verwenden.
**Nicht gleichzeitig** über das Frontend und über `docker compose run` starten – beide leeren dieselben DBs.

Die Liste „Laufzeiten“ zeigt alle Läufe mit Fortschritt, Statistik, HTTP-Baseline und CSV-Downloads. Läufe aus
`docker compose run … k6` meldet k6 dafür zusätzlich an den `app`-Service (`REPORT_URL`, Default
`http://app:8080`); läuft `app` nicht, gibt k6 nur eine Warnung aus, die Messung selbst läuft trotzdem.

## Parameter

Alle optional; ohne Angabe gelten die Vorgaben aus #8.

| k6 Env-Var    | JSON-Feld (`POST /tests/write/runs`) | Default               | Bedeutung |
|---------------|----------------------------------|-----------------------|-----------|
| `OPERATIONS`  | `operations`                     | `insert` (k6 `MODE=write`: alle vier) | Teilmenge von `insert`, `update-filter`, `update-all`, `delete-filter`. |
| `DATABASES`   | `databases`                      | `rel,mongo,mongo-ref` | Beliebige Teilmenge von `rel`, `mongo`, `mongo-schema`, `mongo-ref`, `mongo-cloud`, `mongo-ref-cloud` (die beiden Cloud-Ziele nur mit konfigurierter Cloud-DB, sonst 400; siehe [cloud.md](cloud.md)). |
| `SCALES`      | `scales`                         | `100,1000,100000`     | Anzahl Kunden pro Datensatz (10 – 100.000). |
| `REPETITIONS` | `repetitions`                    | `5`                   | Gemessene Wiederholungen pro Kombination (gehen in die Statistik ein). |
| `WARMUPS`     | `warmups`                        | `1`                   | Aufwärmläufe pro Kombination (werden exportiert, aber nicht ausgewertet). |
| `SEED`        | `seed`                           | `42`                  | Seed des Testdatengenerators. |
| `CHUNK_SIZE`  | `chunkSize`                      | `1000`                | Kunden pro Chunk = pro JDBC-Batch-Transaktion bzw. pro `insertMany`. |
| `MAX_WAIT_S`  | –                                | `7200`                | maximale Laufzeit (setup timeout) in Sekunden (`BASE_URL` setzt die Compose-Datei) |
| `REPORT_URL`  | –                                | `http://app:8080`     | Läufe zusätzlich dorthin melden (Frontend), leer = aus |

Ungültige Werte → HTTP 400 mit Fehlermeldung, es wird nichts gelöscht.
Defaults: 3 DBs × 3 Skalierungen × (1 + 5) Läufe = 54 Messungen, davon 45 ausgewertet;
Laufzeit im Docker-Netzwerk ca. 3–4 Minuten, fast alles davon für 100.000 Kunden.

Endpoints (nur mit `app.testdata.endpoint-enabled=true`, gleicher Schalter wie `/tests/testdata`;
in `docker-compose.yml` ist er für den `app`-Container an, in `application.properties` – also beim Start
aus der IDE – aus, weil die Zeiten dort durch die Port-Weiterleitung verfälscht wären):

| Endpoint | Inhalt |
|----------|--------|
| `POST /tests/write/prepare` | Schritt (`operation`, `database`, `scale`, optional `seed`, `chunkSize`): Datensatz bereitstellen, DB leeren, bei Update/Delete neu befüllen. **nicht gemessen** |
| `POST /tests/write/execute` | gleicher Schritt: nur die Operation, Antwort `{"affected": n}`. **von k6 gemessen**. Ohne direkt vorangehendes `prepare` für genau diesen Schritt → 409 |
| `POST /tests/write/verify` | Schritt + `affected`: DB-Zustand prüfen, Antwort `{"records": n, "storageBytes": b}` (Speicher nur nach Inserts, sonst `null`), Fehler → 409. **nicht gemessen** |
| `GET /tests/write/ping` | leerer Request (204), k6 misst damit den HTTP-Anteil (Baseline) |
| `GET /tests/write/environment?databases=…` | DB-Versionen, Durability, Schreibpfad |
| `POST /tests/write/finish` | `{"databases": [...]}`: JSON-Schema auf `customers` wiederherstellen, Datensatz freigeben |
| `POST /tests/write/runs` | Lauf anmelden: Config normalisieren + validieren (400 bei ungültigen Werten), `id`, Status `RUNNING` |
| `PUT /tests/write/runs/{id}` | Stand von k6: Messungen, Fortschritt, Statistik, Status, CSV |
| `POST /tests/write/runs/abort` | k6 wurde abgebrochen: laufende Läufe → `ABORTED`, JSON-Schema im Hintergrund wiederherstellen |
| `GET /tests/write` | alle von k6 gemeldeten Läufe seit dem Backend-Start, neueste zuerst (nur im Speicher) |
| `GET /tests/write/{id}` | ein Lauf: `status`, `completedSteps/totalSteps`, `measurements`, `summaries`, `baseline`, `environment` |
| `GET /tests/write/{id}/measurements.csv` | alle Einzelmessungen (von k6 erzeugt) |
| `GET /tests/write/{id}/summary.csv` | Statistik (von k6 erzeugt) |
| `POST /tests/write/k6` | k6 im `app`-Container starten (Body wie `/runs`), 202; läuft schon einer → 409, kein k6 vorhanden → 409 |
| `GET /tests/write/k6` | `available`, `running`, `exitCode`, `error`, `config`, `log` (letzte 200 Zeilen der k6-Ausgabe) |

## Ablauf

```
k6: Lauf anmelden (App validiert Parameter)
pro Skalierung:
    pro Operation:
        pro Wiederholung (erst Warmups, dann gemessene):
            pro DB (Reihenfolge rotiert pro Wiederholung):
                POST prepare: Host-Allowlist prüfen, Datensatz bereitstellen    nicht gemessen
                              (fixer Seed, pro Skalierung einmal generiert + gemappt, in der App gehalten),
                              DB leeren, bei Update/Delete Datensatz neu einfügen
                GET  ping:    leerer Request                                     HTTP-Baseline (nur zur Einordnung)
                POST execute: die Operation                                      GEMESSEN von k6 (res.timings.duration)
                POST verify:  betroffene Datensätze + DB-Zustand prüfen         nicht gemessen
k6: Statistik + CSV + JSON → ./benchmark-results/ und an die App (Frontend)
POST finish: JSON-Schema wiederherstellen
```

**Abbruch (Strg+C):** k6 meldet den Abbruch am Ende (`handleSummary` → `POST /tests/write/runs/abort` an
`benchmark-app` und `REPORT_URL`), der Lauf steht dann auf `ABORTED` und das Frontend gibt die Start-Buttons
wieder frei. Ergebnisdateien gibt es für abgebrochene Läufe nicht. Wird k6 hart beendet (z. B. `docker kill`),
markiert die App den Lauf nach 15 Minuten ohne Meldung als `ABORTED` (eine einzelne Operation kann bei
100.000 Kunden einige Minuten dauern, k6 meldet sich vor und nach jeder Messung).

Schlägt die Prüfung fehl (z. B. fehlende Zeilen), endet der Lauf mit Status `FAILED` und k6 mit Exit-Code ≠ 0
(Threshold `checks: rate==1`); bis dahin gemessene Werte bleiben im Report und werden trotzdem gespeichert.

**Was die gemessene Zeit enthält:** `res.timings.duration` = Request senden + Warten auf die Antwort +
Antwort empfangen (ohne Verbindungsaufbau). Also die DB-Operation **plus** HTTP, Spring-Dispatch und das
Lesen des kleinen JSON-Bodys. Diesen Anteil zeigt die **HTTP-Baseline** (`GET /tests/write/ping` direkt vor
jeder Messung, Spalte `httpBaselineMs`, im Docker-Netzwerk ca. 2–3 ms). Bei großen Operationen fällt er kaum
ins Gewicht, bei sehr kurzen (Updates/Deletes mit 100 Kunden, wenige ms) macht er einen großen Teil aus –
Unterschiede in dieser Größenordnung sind daher nicht aussagekräftig.

### Was genau gemessen wird

| DB          | gemessen |
|-------------|----------|
| `rel`       | Katalog (Filme, Serien, Stores + m:n) in einer Transaktion, dann pro Chunk eine Transaktion mit JDBC-Batches für customer, billing_information, orders, order_placement (`RelationalTestDataWriter`, `reWriteBatchedInserts=true`). Inklusive Commit. |
| `mongo`     | pro Chunk ein `insertMany` der eingebetteten `CustomerDocument`s (`MongoCustomerRepository.insertBatch`, inkl. BSON-Konvertierung). Der Katalog steckt in jedem Placement. |
| `mongo-ref` | Katalog einmal (`ref_stores`, `ref_films`, `ref_series`, `ref_store_films`, `ref_store_series`), dann pro Chunk je ein `insertMany` für `ref_customers`, `ref_addresses`, `ref_billings`, `ref_order_placements`, `ref_orders` (`MongoReferencedRepository.insertCatalog` / `insertCustomers`, inkl. Normalisierung + BSON-Konvertierung). |

**Update/Delete** (vorher wird der komplette Datensatz untimed neu eingefügt, damit sich die Tests nicht stören):

| DB          | Update mit/ohne Filter | Delete mit Filter |
|-------------|------------------------|-------------------|
| `rel`       | ein `UPDATE customer SET last_name … [WHERE address_city = ?]` (JDBC) | ein Statement mit data-modifying CTEs: Placements → Bestellungen, Billings, Kunden |
| `mongo`     | `updateMany` auf `customers` (Filter `address.city`) | `deleteMany` auf `customers` – alles ist eingebettet |
| `mongo-ref` | Adress-IDs der Stadt aus `ref_addresses`, dann `updateMany` auf `ref_customers` | `MongoReferencedRepository.deleteByCity`: Kunden, Adressen, Billings, Placements, Bestellungen |

Geprüft wird nach jeder Messung: die von der DB gemeldete Anzahl betroffener Datensätze (beim
`mongo-ref`-Delete ist das die Summe aller Collections, dort zählt daher nur der Zustand) und der
Zustand danach (Kunden mit neuem Nachnamen bzw. verbleibende Zeilen/Dokumente pro Tabelle/Collection).
Indexe: wie beim Insert nur die Schema-Indexe – der Filter auf die Stadt hat auf keiner Seite einen Index.
Da `TRUNCATE` Indizes behält, entfernt der Benchmark vor jedem Lauf die Zusatz-Indizes, die der
Query-Benchmark (Variante „mit Index“) auf `customer` anlegt. Fremdschlüssel-Spalten haben in PostgreSQL
keinen Index – das macht das Delete bei 100.000 Kunden sehr langsam (Ergebnisse und Erklärung: `docs/auswertung.md`).

`records` in den Ergebnissen = betroffene Kunden (beim Insert alle Kunden = Mongo-Dokumente im embedded Modell). Relational
und referenziert werden dafür deutlich mehr Zeilen/Dokumente geschrieben (Billings, Orders,
Placements, Katalog). Alle drei Varianten speichern logisch denselben Datensatz.

## Faire Messung

- **Gleiche Daten:** ein Datensatz pro Skalierung aus dem Testdatengenerator (fixer Seed),
  dieselben Objekte für alle DBs und alle Wiederholungen. Mengengerüst siehe
  [testdatengenerator.md](testdatengenerator.md).
- **Nicht gemessen:** Datengenerierung, Mapping auf `CustomerDocument`, App-Start, prepare/verify-Requests,
  Leeren der DB, Prüfung.
- **Leere DB vor jeder Wiederholung:** `TRUNCATE` der Generator-Tabellen bzw. Drop der
  Collections. Die Mongo-Collections werden direkt danach leer neu angelegt, damit das Anlegen
  nicht im ersten gemessenen Insert passiert. Indexe: nur die Schema-Indexe (PostgreSQL: PKs,
  FKs, Unique-Constraints aus Flyway; MongoDB: `_id`).
- **Verbindungen:** Hikari-Pool und `MongoClient` werden beim App-Start aufgebaut. Warmups fangen
  JIT, erste Prepared Statements und Connection-Pool-Effekte ab.
- **Batching/Transaktionen:** gleiche Chunk-Größe für alle DBs. PostgreSQL: eine Transaktion pro
  Chunk (realistisches Bulk-Load-Muster; MongoDB nutzt hier keine Multi-Dokument-Transaktionen,
  ein `insertMany` pro Chunk ist das Gegenstück). MongoDB: ein `insertMany` pro Chunk und
  Collection (ordered, Standard des Treibers).
- **Reihenfolge:** die DB-Reihenfolge rotiert pro Wiederholung, damit keine DB systematisch
  nach der Hintergrundarbeit (Checkpoints, Autovacuum) einer anderen läuft.
- **Ausreißer:** alle Einzelmessungen bleiben im Export, die Statistik enthält Median und
  Standardabweichung neben dem Mittelwert.

### Dauerhaftigkeit (Durability)

Die beiden Systeme bestätigen einen Schreibvorgang zu unterschiedlichen Zeitpunkten, gemessen wird
jeweils mit den **Standardeinstellungen**:

- **PostgreSQL** (`synchronous_commit = on`): der Commit kehrt erst zurück, wenn das WAL auf die
  Platte geschrieben (fsync) ist. Jede Chunk-Transaktion bezahlt also einen Flush.
- **MongoDB** (Standalone, Write Concern im Client nicht gesetzt → Server-Default `w:1`): der
  Insert wird bestätigt, sobald er im Speicher angewendet ist; das Journal wird nicht abgewartet
  (WiredTiger schreibt es alle 100 ms). Ein Absturz direkt nach der Bestätigung kann die letzten
  Schreibvorgänge verlieren.

MongoDB hat damit beim Schreiben einen strukturellen Vorteil. Die tatsächlichen Einstellungen stehen
in jeder JSON-Datei unter `environment` (`postgresSynchronousCommit`, `mongoWriteConcernClient`,
`mongoTopology`; `mongoWriteConcernServerDefault` ist auf einem Standalone-Server `n/a`, weil
`getDefaultRWConcern` dort nicht unterstützt wird – es gilt `w:1`).

## Ausgabe

k6 schreibt pro Lauf drei Dateien nach `./benchmark-results/`, Name `<mode>-<yyyyMMdd-HHmmss>` (`insert-…` bzw. `write-…`, UTC-Startzeit):

| Datei | Inhalt |
|-------|--------|
| `insert-….csv`         | jede Einzelmessung. Spalten wie die k6-CSV aus #6/#7 (`id,database,scale,indexVariant,status,operation,durationMs`) plus `repetition,warmup,records,storageBytes,httpBaselineMs`. `durationMs` = von k6 gemessene Dauer des `execute`-Requests, 3 Nachkommastellen. |
| `insert-…-summary.csv` | pro Operation, DB und Skalierung: `n,meanMs,medianMs,minMs,maxMs,stddevMs,records,recordsPerSecond,storageBytes` (ohne Warmups, Standardabweichung = Stichprobe). |

**Speicherbedarf (`storageBytes`):** nach jedem Insert (`insert`, `insert-one`) ermittelt `/verify` (nicht
gemessen) den Speicher des Datensatzes: PostgreSQL `pg_total_relation_size` (Tabelle + Indexe + TOAST) über alle
Generator-Tabellen, MongoDB `collStats` → `size + totalIndexSize` (bei `mongo-ref` über alle `ref_*`-Collections).
Bei Updates/Deletes bleibt die Spalte leer.
| `insert-….json`        | kompletter Report: `config`, `status`, `environment` (DB-Versionen, Durability, Insert-Pfad), alle `measurements`, `summaries`, `baseline`. |

## Messumgebung: Host vs. Docker-Netzwerk

Gleicher Code, gleiche Daten, Mittelwert in ms (3 Wiederholungen), App einmal auf dem Windows-Host
und einmal im Docker-Netzwerk:

| Kunden | `rel` Host | `rel` Docker | `mongo` Host | `mongo` Docker | `mongo-ref` Host | `mongo-ref` Docker |
|-------:|-----------:|-------------:|-------------:|---------------:|-----------------:|-------------------:|
| 10     | 25         | 25           | 49           | 9              | 358              | 13                 |
| 100    | 166        | 44           | 62           | 17             | 356              | 14                 |
| 1.000  | 251        | 192          | 378          | 170            | 219              | 45                 |

Über den Host bleibt `mongo-ref` bis 300 Kunden konstant bei ~355 ms, und die Werte springen in
~40-ms-Stufen – typisch für TCP-Verzögerungen in der Port-Weiterleitung von Docker Desktop, nicht für
die Datenbanken. Im Docker-Netzwerk wachsen alle Zeiten erwartungsgemäß mit der Datenmenge.

## Abgrenzung zum Query-Benchmark (`BenchmarkRunner`)

Der bestehende Benchmark unter `benchmark/` (`BenchmarkRunner`, `/tests/run`, `/tests/compare`)
misst Finds, Updates, Delete und die Aggregation. Beide laufen über k6; der Insert-Benchmark ist
bewusst ein eigener Lauf, nutzt aber dieselben Bausteine, wo es die Anforderungen aus #8 zulassen.

**Gemeinsam genutzt:**

- Dokumentmodell `CustomerDocument`
- `MongoCustomerRepository.insertBatch` (Insert für `mongo`)
- `MongoReferencedRepository` (Normalisierung + Insert für `mongo-ref`; `insertBatch` ist dafür
  in `insertCatalog` und `insertCustomers` aufgeteilt, Verhalten von `insertBatch` unverändert)
  inkl. der `ref_*`-Collection-Namen
- k6-Skript `k6/benchmark.js` (eigener `MODE=insert`) und die CSV-Spalten der Auswertung
  (`id,database,scale,indexVariant,status,operation,durationMs`)

**Bewusst getrennt:**

| Thema | `BenchmarkRunner` | Insert-Benchmark | Grund |
|---|---|---|---|
| Testdaten | `generateDocuments` (synthetisch, `Benchmarkstadt`) | Testdatengenerator (fixer Seed) | #8 verlangt den Generator; die Finds im Query-Benchmark hängen an `Benchmarkstadt` |
| Reset | löscht nur `bench.user.*`, Seed-Daten bleiben | leert die DB komplett | Insert-Zeiten nur auf leerer DB vergleichbar |
| PostgreSQL-Insert | JPA (`JpaPersistenceRepository`) | JDBC-Batch (`RelationalTestDataWriter`) | Entscheidung für #8: Treiber gegen Treiber |
| Zeitmessung | in der App, ein Lauf, ganze ms | **in k6** (HTTP-Dauer von `execute`), Warmups + Wiederholungen, Statistik in k6 | Aufgabe: Tests mit k6 |

**Für die Auswertung:** die INSERT-Zahlen für #8 kommen aus `MODE=insert`, nicht aus
`insertBatchMs` des `BenchmarkRunner` (anderer Datensatz, anderer Pfad, keine Wiederholungen).
