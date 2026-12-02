# Auswertung: PostgreSQL vs. MongoDB (Issue #11)

Gegenüberstellung aller Messungen aus #6–#10 und #16 sowie lokal vs. Cloud (Abschnitt 7): **Operation × Skalierung × Datenbank**.
Alle Zeiten in Millisekunden, **fett** = schnellste Datenbank in der Zeile.

| Kürzel | Datenbank / Modell |
|---|---|
| `rel` | PostgreSQL 17.6, normalisiert (customer, billing_information, orders, order_placement, Katalog-Tabellen) |
| `mongo` | MongoDB 7.0, **embedded**: ein Dokument pro Kunde inkl. Adresse, Billings, Bestellungen und dem kompletten Store-Katalog pro Bestellung (~6 KB) |
| `mongo-schema` | wie `mongo`, Collection mit aktivem JSON-Schema-Validator (#16) |
| `mongo-ref` | MongoDB 7.0, **referenziert**: eine Collection pro Entität, Verknüpfung über IDs (wie Fremdschlüssel) |

## Messaufbau

- **Umgebung:** alles im Docker-Netzwerk (App-Container ↔ DB-Container), Java 24, ein Rechner.
  Gemessen wird in der App direkt um die Datenbank-Aufrufe (`System.nanoTime`), ohne HTTP und App-Start.
- **Schreib-Benchmarks** (Insert, Update, Delete; `docs/write-benchmark.md`): Datensatz aus dem
  Testdatengenerator (Seed 42), vor **jeder** Messung leere DB bzw. frisch eingefügter Datensatz,
  1 Aufwärmlauf + **5 Wiederholungen**, Tabellen zeigen den **Mittelwert**. Nach jeder Messung wird die Anzahl
  der betroffenen Datensätze geprüft. Filter = häufigste Stadt (36.409 von 100.000 Kunden ≈ 36 %).
  Chunks à 1.000 Kunden (PostgreSQL: eine Transaktion mit JDBC-Batches, MongoDB: ein `insertMany`).
- **Query-Benchmark** (Finds, Aggregation; `docs/benchmark-abfragen.md`): Benchmark-Runner des Teams,
  synthetische Kunden in der Stadt „Benchmarkstadt“, **je ein Lauf** (n = 1) ohne und mit Index.
  Alle Läufe lieferten auf allen drei Datenbanken dieselben Ergebnisse (`countsMatch`).
- **Dauerhaftigkeit:** PostgreSQL wartet bei jedem Commit auf das Schreiben des WAL (`synchronous_commit=on`),
  MongoDB (Standalone, Default-Write-Concern `w:1`) bestätigt, ohne auf das Journal zu warten. Das ist ein
  struktureller Vorteil für MongoDB bei allen Schreiboperationen.
- **Streuung:** Variationskoeffizient pro Zelle meist unter 10 %, maximal 33 % (sehr kurze Updates bei 100 Kunden).
  Unterschiede unter etwa Faktor 1,5 bei Werten im einstelligen ms-Bereich sind daher nicht aussagekräftig.

## 1. Writes (Insert)

Kompletten Datensatz in eine leere Datenbank einfügen.

| Kunden | rel | mongo | mongo-schema | mongo-ref |
|---:|---:|---:|---:|---:|
| 100 | 38,6 | 13,4 | 13,2 | **7,4** |
| 1.000 | 170 | 144 | 132 | **31,2** |
| 100.000 | 15.007 | 12.568 | 13.363 | **2.788** |

**Interpretation:** MongoDB referenziert ist mit Abstand am schnellsten (~5× schneller als PostgreSQL), weil
kleine Dokumente ohne Fremdschlüsselprüfung und ohne Warten auf das Journal geschrieben werden. Das
embedded Modell verliert diesen Vorteil fast vollständig: jedes Dokument enthält den kompletten
Store-Katalog pro Bestellung, bei 100.000 Kunden werden so rund 570 MB statt weniger MB geschrieben.
PostgreSQL ist am langsamsten, weil es vier Tabellen samt Fremdschlüsselprüfung befüllt und bei jedem
Commit auf die Festplatte wartet.

## 2. Finds

Je ein Lauf (n = 1). `findAll`/`findByCity` liefern komplette Kunden, die Projektionen nur `id, nickname, city`.

**Ohne Index**

| Operation | Kunden | rel | mongo | mongo-ref |
|---|---:|---:|---:|---:|
| findAll | 100 | 57,0 | 57,0 | **30,0** |
| findAll | 1.000 | 69,0 | 157 | **34,0** |
| findAll | 100.000 | 2.606 | 11.486 | **1.823** |
| findByCity | 100 | 24,0 | **21,0** | 35,0 |
| findByCity | 1.000 | **54,0** | 142 | 79,0 |
| findByCity | 100.000 | **2.157** | 11.670 | 5.237 |
| findByCityProjection | 100 | **4,0** | 5,0 | 26,0 |
| findByCityProjection | 1.000 | **3,0** | **3,0** | 60,0 |
| findByCityProjection | 100.000 | **85,0** | 238 | 3.561 |
| findByCityProjectionSorted | 100 | **2,0** | 7,0 | 26,0 |
| findByCityProjectionSorted | 1.000 | 5,0 | **4,0** | 60,0 |
| findByCityProjectionSorted | 100.000 | **86,0** | 876 | 3.608 |

**Mit Index** (Stadt und Nickname; bei `mongo-ref` zusätzlich die Verknüpfungsfelder)

| Operation | Kunden | rel | mongo | mongo-ref |
|---|---:|---:|---:|---:|
| findAll | 100 | **25,0** | 37,0 | 30,0 |
| findAll | 1.000 | 49,0 | 140 | **36,0** |
| findAll | 100.000 | 2.682 | 11.648 | **1.311** |
| findByCity | 100 | **15,0** | **15,0** | 36,0 |
| findByCity | 1.000 | **39,0** | 105 | 82,0 |
| findByCity | 100.000 | **2.396** | 12.453 | 4.796 |
| findByCityProjection | 100 | 2,0 | **1,0** | 31,0 |
| findByCityProjection | 1.000 | **1,0** | 3,0 | 65,0 |
| findByCityProjection | 100.000 | **82,0** | 199 | 3.860 |
| findByCityProjectionSorted | 100 | **1,0** | **1,0** | 27,0 |
| findByCityProjectionSorted | 1.000 | **3,0** | 4,0 | 61,0 |
| findByCityProjectionSorted | 100.000 | 194 | **164** | 3.759 |

**Interpretation:** Bei vollständigen Kunden ist MongoDB embedded überraschend die langsamste Variante
(11,5 s bei 100.000), weil jedes ~6 KB große Dokument mit dem eingebetteten Katalog gelesen und übertragen
werden muss – die vermiedenen Joins helfen nicht, wenn die Dokumente so groß sind. Bei Projektionen ist
PostgreSQL am schnellsten (eine Tabelle, drei Spalten), MongoDB embedded liegt knapp dahinter; MongoDB
referenziert ist hier am langsamsten, weil die Stadt nur über ein `$lookup` auf die Adressen gefiltert
werden kann.

**Wirkung der Indizes (#14):** fast keine – der Filter „Benchmarkstadt“ trifft im Query-Benchmark **alle**
Benchmark-Kunden, ein Index hilft bei 100 % Treffern nicht. Deutlich hilft er nur, wo sortiert wird:
`findByCityProjectionSorted` auf MongoDB embedded 876 → 164 ms (5,3×), weil die Sortierung über den
Nickname-Index statt im Speicher erfolgt.

## 3. Aggregation (Summe der Bestellbeträge pro Stadt)

| Index | Kunden | rel | mongo | mongo-ref |
|---|---:|---:|---:|---:|
| ohne | 100 | 30,0 | **9,0** | 148 |
| ohne | 1.000 | 14,0 | **4,0** | 242 |
| ohne | 100.000 | **51,0** | 154 | 9.844 |
| mit | 100 | 16,0 | **5,0** | 155 |
| mit | 1.000 | 14,0 | **4,0** | 269 |
| mit | 100.000 | **56,0** | 146 | 10.101 |

**Interpretation:** Bei kleinen Datenmengen gewinnt MongoDB embedded, weil alle Daten im Dokument liegen und
keine Joins nötig sind. Bei 100.000 Kunden ist PostgreSQL ~3× schneller: `GROUP BY` mit Joins ist eine
Kernkompetenz relationaler Datenbanken, während MongoDB jedes große Dokument per `$unwind` aufbrechen muss.
MongoDB referenziert ist mit drei hintereinander geschalteten `$lookup`-Stufen um zwei Größenordnungen langsamer.

## 4. Updates

**Update mit Filter** (Nachname aller Kunden der häufigsten Stadt)

| Kunden | betroffen | rel | mongo | mongo-schema | mongo-ref |
|---:|---:|---:|---:|---:|---:|
| 100 | 31 | 1,9 | **1,3** | 1,4 | 1,5 |
| 1.000 | 346 | 5,2 | 5,6 | 7,7 | **4,5** |
| 100.000 | 36.409 | 489 | 846 | 967 | **347** |

**Update ohne Filter** (Nachname aller Kunden)

| Kunden | betroffen | rel | mongo | mongo-schema | mongo-ref |
|---:|---:|---:|---:|---:|---:|
| 100 | 100 | 2,1 | 2,2 | 2,7 | **1,2** |
| 1.000 | 1.000 | 10,7 | 18,4 | 26,5 | **7,0** |
| 100.000 | 100.000 | 1.298 | 1.632 | 2.426 | **570** |

**Interpretation:** MongoDB referenziert ist am schnellsten, weil nur die kleinen Kunden-Dokumente geändert
werden. Beim embedded Modell muss MongoDB für jede Änderung das große Dokument (inkl. Katalog) lesen und neu
schreiben – dadurch ist es bei 100.000 Kunden sogar langsamer als PostgreSQL, das nur eine schmale Zeile pro
Kunde ändert. Ohne Index auf der Stadt durchsuchen alle Varianten die ganze Tabelle bzw. Collection; der
Unterschied kommt also aus der Datenmenge pro Datensatz, nicht aus dem Suchen.

## 5. Delete (mit Filter)

Kunden der häufigsten Stadt löschen, inklusive Billings, Bestellungen und Placements.

| Kunden | betroffen | rel | mongo | mongo-schema | mongo-ref |
|---:|---:|---:|---:|---:|---:|
| 100 | 31 | 5,9 | **0,9** | **0,9** | 4,4 |
| 1.000 | 346 | 74,5 | 2,5 | **2,3** | 17,3 |
| 100.000 | 36.409 | 345.051 | **179** | 202 | 1.886 |

**Experiment: PostgreSQL mit Index auf den Fremdschlüsseln** (`order_placement.customer_id`,
`billing_information.customer_id`, nur für diese Messung angelegt)

| Kunden | betroffen | rel ohne FK-Index | rel mit FK-Index | Faktor | mongo |
|---:|---:|---:|---:|---:|---:|
| 100 | 31 | 5,9 | 7,2 | 0,8× | 0,9 |
| 1.000 | 346 | 74,5 | 50,4 | 1,5× | 2,5 |
| 100.000 | 36.409 | 345.051 | 4.958 | 70× | 179 |

**Interpretation:** Löschen ist die klarste Stärke des embedded Modells: ein Kunde ist ein Dokument, ein
`deleteMany` entfernt alles auf einmal (179 ms für 36.409 Kunden). PostgreSQL braucht ohne Index auf den
Fremdschlüsseln fast 6 Minuten, weil für jeden gelöschten Kunden die Tabellen `order_placement` und
`billing_information` komplett nach abhängigen Zeilen durchsucht werden – PostgreSQL legt solche Indizes nicht
automatisch an. Mit Index sinkt die Zeit um den Faktor 70 auf ~5 s; das normalisierte Modell bleibt
trotzdem langsamer, weil Daten in vier Tabellen gelöscht und mehrere Indizes gepflegt werden müssen.

## 6. JSON-Schema-Validierung (#16)

MongoDB embedded ohne und mit `$jsonSchema`-Validator (gleiche Daten, gleiche Collection).

| Operation | Kunden | mongo | mongo mit Schema | Mehraufwand |
|---|---:|---:|---:|---:|
| insert | 100 | 13,4 | 13,2 | -1 % |
| insert | 1.000 | 144 | 132 | -8 % |
| insert | 100.000 | 12.568 | 13.363 | +6 % |
| update-filter | 100 | 1,3 | 1,4 | +8 % |
| update-filter | 1.000 | 5,6 | 7,7 | +38 % |
| update-filter | 100.000 | 846 | 967 | +14 % |
| update-all | 100 | 2,2 | 2,7 | +19 % |
| update-all | 1.000 | 18,4 | 26,5 | +44 % |
| update-all | 100.000 | 1.632 | 2.426 | +49 % |
| delete-filter | 100 | 0,9 | 0,9 | -1 % |
| delete-filter | 1.000 | 2,5 | 2,3 | -10 % |
| delete-filter | 100.000 | 179 | 202 | +12 % |

**Interpretation:** Beim Einfügen kostet das Schema kaum etwas (+6 % bei 100.000, kleinere Werte liegen in der
Messstreuung), weil vor allem das Schreiben auf die Platte dominiert. Bei Updates ist der Aufwand deutlich
höher (bis +49 %), da MongoDB nach jeder Änderung das komplette – hier große – Dokument erneut gegen das
Schema prüft. Löschen wird nicht validiert; die Unterschiede dort sind Messstreuung.

## 7. Lokal vs. Cloud

Dieselben Tests gegen **MongoDB Atlas (Free Tier, Frankfurt)**; Einrichtung und Grenzen: `docs/cloud.md`.
Nur MongoDB läuft in der Cloud, die App bleibt lokal im Docker-Container. `×` = Cloud-Zeit / lokale Zeit.

| | lokal | Cloud |
|---|---|---|
| Server | MongoDB 7.0, Standalone, im Docker-Netzwerk | MongoDB 8.0, Replica Set mit 3 Knoten, AWS Frankfurt |
| Schreibbestätigung | `w:1` (ein Server) | `w:majority` (2 von 3 Knoten) |
| Round Trip (Ping, Median) | < 1 ms | ~20 ms |

**Speicherlimit:** Atlas Free erlaubt 512 MB, gezählt wird die **unkomprimierte** Größe. 100.000 Kunden passen
im embedded Modell nicht (~600 MB, gemessen 299 MB bei 50.000), daher ist die größte Cloud-Skalierung
**50.000 Kunden**. Das referenzierte Modell würde mit 100.000 Kunden passen (~110 MB), ein einziger Insert hätte
wegen der Drosselung (siehe unten) aber rund 25 Minuten gedauert; es wurde daher ebenfalls mit 50.000 gemessen.

### Schreiben

Mittelwert aus 3 Wiederholungen (100–10.000: mit Aufwärmlauf; 50.000: ohne Aufwärmlauf; `mongo-ref` bei
50.000 nur 1 Lauf, wegen Laufzeit und Datenvolumen). Werte in ms.

**Insert**

| Kunden | mongo | mongo-cloud | × | mongo-ref | mongo-ref-cloud | × |
|---:|---:|---:|---:|---:|---:|---:|
| 100 | 13,9 | 544 | 39 | 9,7 | 4.935 | 509 |
| 1.000 | 117 | 4.061 | 35 | 32,4 | 16.168 | 499 |
| 10.000 | 1.180 | 38.145 | 32 | 252 | 161.936 | 642 |
| 50.000 | 6.268 | 187.318 | 30 | 1.256 | 743.843 | 592 |

**Update mit Filter** (häufigste Stadt)

| Kunden | mongo | mongo-cloud | × | mongo-ref | mongo-ref-cloud | × |
|---:|---:|---:|---:|---:|---:|---:|
| 100 | 3,0 | 41,8 | 14 | 3,0 | 60,6 | 20 |
| 1.000 | 6,5 | 84,8 | 13 | 5,6 | 1.100 ¹ | 196 |
| 10.000 | 97,5 | 710 | 7 | 32,2 | 497 | 15 |
| 50.000 | 488 | 2.190 | 4 | 151 | 2.284 | 15 |

**Update aller Kunden**

| Kunden | mongo | mongo-cloud | × | mongo-ref | mongo-ref-cloud | × |
|---:|---:|---:|---:|---:|---:|---:|
| 100 | 3,8 | 44,3 | 12 | 2,6 | 44,3 | 17 |
| 1.000 | 17,4 | 145 | 8 | 7,2 | 440 ¹ | 61 |
| 10.000 | 174 | 1.145 | 7 | 54,6 | 2.368 ¹ | 43 |
| 50.000 | 807 | 8.469 | 10 | 301 | 7.592 | 25 |

**Delete mit Filter**

| Kunden | mongo | mongo-cloud | × | mongo-ref | mongo-ref-cloud | × |
|---:|---:|---:|---:|---:|---:|---:|
| 100 | 2,2 | 29,0 | 13 | 5,6 | 180 | 32 |
| 1.000 | 4,4 | 45,6 | 10 | 16,9 | 1.035 ¹ | 61 |
| 10.000 | 18,9 | 221 | 12 | 135 | 7.207 | 53 |
| 50.000 | 85,2 | 1.563 | 18 | 764 | 39.187 | 51 |

¹ starke Streuung (Standardabweichung größer als der halbe Mittelwert): einzelne Wiederholungen waren um ein
Vielfaches langsamer, typisch für einen geteilten Cloud-Server.

### Lesen und Aggregation

Query-Benchmark, je ein Lauf (n = 1), ohne Index. Vor jedem Lauf war die Datenbank leer (lokal und Cloud).
Finds liefern höchstens 1.000 Kunden. Werte in ms.

| Operation | Kunden | mongo | mongo-cloud | mongo-ref | mongo-ref-cloud |
|---|---:|---:|---:|---:|---:|
| findAll | 100 | 12 | 124 | 12 | 242 |
| findAll | 1.000 | 110 | 599 | 17 | 447 |
| findAll | 10.000 | 107 | 583 | 22 | 474 |
| findAll | 50.000 | 109 | 605 | – | – |
| findByCityProjection | 100 | 0 | 22 | 4 | 27 |
| findByCityProjection | 1.000 | 2 | 72 | 36 | 107 |
| findByCityProjection | 10.000 | 2 | 52 | 39 | 103 |
| findByCityProjection | 50.000 | 1 | 51 | – | – |
| Aggregation | 100 | 1 | 21 | 11 | 36 |
| Aggregation | 1.000 | 1 | 25 | 88 | 165 |
| Aggregation | 10.000 | 13 | 58 | 908 | 1.463 |
| Aggregation | 50.000 | 67 | 205 | – | – |

### Interpretation

- **Latenz bestimmt kleine Operationen.** Jeder Befehl braucht in der Cloud mindestens einen Round Trip über
  das Internet (~20 ms) statt unter 1 ms im Docker-Netzwerk. Operationen, die lokal wenige Millisekunden
  dauern, werden dadurch 10–40× langsamer, obwohl die Datenbank selbst kaum mehr arbeitet. Je größer die
  Datenmenge, desto mehr fällt die eigentliche Arbeit ins Gewicht und desto kleiner wird der Faktor
  (Update mit Filter, embedded: 14× bei 100, 4× bei 50.000 Kunden).
- **Übertragene Datenmenge.** `findAll` liefert 1.000 komplette Kunden: embedded rund 6 MB, die übers
  Internet ~0,5 s statt ~0,1 s brauchen. Projektionen (nur 3 Felder) und Aggregationen (wenige Ergebniszeilen)
  übertragen kaum Daten, dort bleibt fast nur die Latenz übrig (+20–140 ms).
- **Schreibbestätigung.** Lokal bestätigt ein einzelner Server (`w:1`), in Atlas wartet jede Schreiboperation,
  bis die Mehrheit des Replica Sets (2 von 3 Knoten) sie hat. Das ist sicherer, aber langsamer und erklärt
  einen Teil des Unterschieds bei Updates und Deletes.
- **Drosselung im Free Tier dominiert Inserts.** Inserts erreichen in der Cloud nur ~270 Dokumente/s
  (embedded) bzw. ~500 Dokumente/s (referenziert, 7–8 kleine Dokumente pro Kunde), unabhängig von der
  Batchgröße. Darum wird das lokal schnellste Modell (`mongo-ref`) in der Cloud zum langsamsten: 50.000 Kunden
  brauchen 12,4 Minuten statt 1,3 Sekunden (~600×). Auch das Löschen vieler kleiner Dokumente (`mongo-ref`,
  ~130.000 Dokumente bei 50.000 Kunden) ist stark gebremst. `updateMany` über viele Dokumente ist dagegen nur
  4–25× langsamer. **Die Rangfolge der Modelle aus den lokalen Messungen lässt sich deshalb nicht auf die
  Cloud übertragen**: dort zählt vor allem die Anzahl der Dokumente und Round Trips.
- **Free Tier ≠ Produktion.** Der Free-Tier-Cluster teilt sich Hardware mit anderen Kunden, ist auf
  100 Operationen/s und 10 GB Datenübertragung pro Woche begrenzt und hat eine andere MongoDB-Version (8.0 statt
  7.0). Die Cloud-Werte zeigen daher den Einfluss von Netzwerk und Tarif-Grenzen, nicht die Leistung von
  MongoDB selbst. Ein bezahlter Cluster ohne Drosselung und in der Nähe der App (z. B. App und DB in derselben
  Cloud-Region) würde deutlich näher an den lokalen Werten liegen.
- **Aussagekraft:** Die Query-Werte und `mongo-ref` bei 50.000 sind Einzelläufe (n = 1); Unterschiede unter
  Faktor 2 sind dort nicht belastbar. Die großen Faktoren (Inserts, Latenz) sind aber eindeutig.

## Gesamtfazit

| Operation | schnellste DB (100.000 Kunden) | Grund |
|---|---|---|
| Insert | MongoDB referenziert | kleine Dokumente, keine FK-Prüfung, kein Warten auf das Journal |
| Find (ganze Kunden) | MongoDB referenziert / PostgreSQL | embedded Dokumente sind zu groß |
| Find (Projektion, Sortierung) | PostgreSQL | schmale Zeilen, eine Tabelle |
| Aggregation | PostgreSQL | `GROUP BY` mit Joins im Datenbankkern |
| Update | MongoDB referenziert | nur kleine Dokumente betroffen |
| Delete | MongoDB embedded | ein Dokument pro Kunde, keine abhängigen Tabellen |

- **MongoDB ist schneller**, wenn eine Operation einen Kunden als Ganzes betrifft (Delete, Insert) oder
  kleine Dokumente schreibt (referenziertes Modell). Ein Teil des Vorsprungs beim Schreiben kommt von der
  schwächeren Standard-Dauerhaftigkeit (`w:1` ohne Journal).
- **PostgreSQL ist schneller** bei Auswertungen (Aggregation) und gezielten Abfragen einzelner Spalten.
- **Das embedded Modell ist kein Selbstläufer:** die absichtliche Redundanz (kompletter Katalog in jeder
  Bestellung) macht Dokumente so groß, dass Lesen und Ändern ganzer Kunden langsamer wird als relational.
- **Cloud (MongoDB Atlas Free):** alle Operationen sind langsamer, kleine um die Netzwerklatenz, Inserts
  wegen der Drosselung des Free Tiers um bis zu Faktor 600. Lokale Rangfolgen gelten dort nicht.
- **Indizes** helfen nur bei selektiven Filtern oder Sortierungen; fehlende Indizes auf Fremdschlüsseln
  machen das Löschen in PostgreSQL um zwei Größenordnungen langsamer.

## Rohdaten

Im Ordner `docs/auswertung/`:

| Datei | Inhalt |
|---|---|
| `write-summary.csv`, `write-measurements.csv`, `write-report.json` | Schreib-Benchmark, alle vier Datenbanken (Lauf vom 28.11.2026) |
| `write-rel-summary.csv`, `write-rel-measurements.csv`, `write-rel-report.json` | Neumessung PostgreSQL (29.11.2026) – diese `rel`-Werte stehen in den Tabellen. Im ersten Lauf lagen noch zwei Indizes aus dem Query-Benchmark auf `customer`; der Write-Benchmark entfernt sie jetzt vor jedem Lauf. |
| `write-rel-fk-index-*` | Experiment Delete mit Fremdschlüssel-Indizes |
| `query-compare.json` | Query-Benchmark ohne/mit Index, 100 / 1.000 / 100.000 |
| `cloud-write-summary.csv`, `cloud-write-measurements.csv`, `cloud-write.json` | Lokal vs. Cloud, Schreiben, 100 / 1.000 / 10.000 (2.12.2026) |
| `cloud-write-50k-embedded-*`, `cloud-write-50k-ref-*` | Lokal vs. Cloud, Schreiben, 50.000 Kunden |
| `cloud-query.json`, `local-query.json` | Lokal vs. Cloud, Query-Benchmark (Einzelläufe ohne Index) |

Neu messen: Frontend (Karten im Tab „Tests“) oder k6 (`MODE=write`, `MODE=compare`), siehe
`docs/write-benchmark.md`.
