# Theorieteil: Relationale Datenbank vs. MongoDB

Einordnung des praktischen Vergleichs in diesem Projekt. Alle Aussagen
beziehen sich auf das tatsächlich implementierte Referenzprojekt
(Postgres-Schema in `docs/Videothek.puml`, Migrationen in
`src/main/resources/db/migration/`) und die eigenen Messergebnisse in
`docs/auswertung.md`.

## 1. Relationale und dokumentenorientierte Datenbanken

**Relationale Datenbanken** (z. B. PostgreSQL) speichern Daten in
Tabellen mit festem Schema: Spalten haben definierte Typen, Zeilen
werden über Primär- und Fremdschlüssel verknüpft. Integrität wird durch
Constraints (NOT NULL, UNIQUE, FOREIGN KEY) erzwungen, Abfragen laufen
als SQL mit Joins, Aggregation (`GROUP BY`) und Transaktionen mit
ACID-Garantie. Das Modell ist auf **normalisierte**, redundanzarme
Speicherung ausgelegt.

**Dokumentenorientierte Datenbanken** (z. B. MongoDB) speichern Daten als
JSON-ähnliche Dokumente (BSON) in Collections. Es gibt kein fixes
Schema auf Datenbankebene (optional per JSON-Schema-Validator, siehe
`docs/json-schema.md`), Dokumente können beliebig verschachtelt sein.
Verknüpfungen erfolgen über `_id`-Referenzen (Referencing) oder durch
Einbetten von Sub-Dokumenten (Embedding). MongoDB ist schema-flexibel
und auf **denormalisierte, lesefreundliche** Aggregation von Daten
ausgelegt; Transaktionen sind möglich, aber die übliche Unit ist das
Einzeldokument.

## 2. Relationales Schema des Referenzprojekts

Das Videothek-Schema (Flyway `V1.0.0__initial_schema.sql` +
`V1.1.0__add_film_poster.sql`, Visualisierung `docs/Videothek.puml`)
besteht aus diesen Tabellen:

| Entität | Inhalt | Beziehungen |
|---|---|---|
| `customer` | Stammdaten + Adresse als Spalten (`address_street`, `address_city`, `address_zip_code`, `address_country`) | 1:n zu `billing_information`, 1:n zu `order_placement` |
| `billing_information` | Kartendaten je Kunde | n:1 zu `customer` |
| `order_placement` | Verleihvorgang (Ausleihe, Rückgabe) | n:1 zu `customer` und n:1 zu `orders` |
| `orders` | Bestellung mit `total_amount` | n:1 zu `store` |
| `store` | Filiale | **m:n** zu `film` und `series` |
| `film`, `series` | Katalog (Titel, Jahr, Länge/Episoden) | **m:n** zu `store` |
| `store_films`, `store_series` | Join-Tabellen | m:n-Träger |
| `film_genres`, `film_languages`, `series_genres`, `series_languages` | Element-Collections (Wertelisten) | 1:n je Film/Serie |
| `phone_numbers` | verwaiste Tabelle, nicht mit dem Rest verknüpft | — |

**Die zentrale M:N-Beziehung** ist *Store ↔ Film* und *Store ↔ Series*:
Ein Film kann in mehreren Filialen geführt werden, eine Filiale führt
viele Filme. Relational wird das über die Join-Tabellen `store_films`
(Primärschlüssel `(store_id, film_id)`) und `store_series` abgebildet –
jede Zeile ein Verknüpfungspaar, integrität über zwei Fremdschlüssel.
Weitere m:n-Beziehungen stecken in den Element-Collections
(Genre/Language je Film/Serie) und faktisch auch in
`order_placement ↔ orders` (eine Bestellung wird von genau einem Kunden
verliehen, ein Verleih bezieht sich auf genau eine Bestellung –
`order_id` ist in `order_placement` unique, also 1:0..1).

## 3. MongoDB-Embedded-Modell

Implementiert in `nosql/MongoCustomerRepository.java` +
`nosql/model/CustomerDocument.java`, Dokumentbeispiel
`src/main/resources/nosql/customer-document.example.json`, Modell-
begründung in `docs/mongo-dokumentmodell.md`.

**Modell:** Ein Kunde = **ein Dokument**. Adresse, Billing-Daten und
alle `orderPlacements` (inkl. der Order und dem kompletten
Store-Katalog: 10 Films + 10 Series mit Sprachen und Genres) sind als
Sub-Dokumente/Arrays eingebettet. Es existiert **keine** Referenz auf
eine andere Collection – `_id` ist die einzige Verknüpfung nach außen.

**Begründung für die Frontend-Zugriffe:** Die Kundenansicht des
Frontends braucht auf einen Blick Stammdaten, Adresse, Zahlungsdaten
und den kompletten Verleih-Verlauf. Im relationalen Schema sind das
6+ Tabellen, die per JOINs zusammengeführt werden müssten; im
Embedded-Modell liefert **ein einziger `find` auf `_id`** die komplette
Ansicht – kein N+1-Problem, kein client-seitiges Nachladen, keine
Round-Trips. Genau das ist der im Unterricht behandelte
„embedding für den Frontend"-Fall: Lesezugriffe auf ein Aggregat von
Daten, das immer gemeinsam angezeigt wird.

## 4. Unterschiede: relationale Abbildung vs. eingebettetes JSON

| Aspekt | Relational (Postgres) | MongoDB embedded |
|---|---|---|
| Speichereinheit | Zeile in normalisierter Tabelle | ganzes Dokument (~6 KB pro Kunde) |
| Katalog (Film/Serie/Genre) | je einmal in `film`/`series`/Join-Tabellen | **in jedem** `orderPlacement` jedes Kundendokuments dupliziert |
| Verknüpfung | Fremdschlüssel + JOIN | keine – Daten liegen im Dokument |
| Schema | starr, DB-seitig erzwungen | flexible BSON-Struktur, optional JSON-Schema-Validator |
| Einzel-Update | `UPDATE` nur der betroffenen Spalte/Zeile | ganzes Dokument wird gelesen, geändert, neu geschrieben |
| Integrität | FK-Constraints, UNIQUE | keine FK-Integrität; Duplikate möglich (bewusst im Modell) |
| Geeignet für | Auswertungen, Joins, Änderungen kleiner Teile | Lesen/Ausliefern eines Aggregats als Ganzes |

Die Einbettung tauscht also **Speicher und Schreibkosten gegen
Leseeinfachheit**: kein Join, aber jede Änderung und jede Kopie des
Katalogs kostet Aufwands. Wie extrem das ist, zeigt das Projekt: der
Store-Katalog (in der relationalen DB je einmal gespeichert) steckt in
diesem Modell in **jeder Bestellung jedes Kunden** – bei 100.000
Kunden sind das grob 570 MB BSON statt weniger MB (vgl.
`docs/auswertung.md` §1).

## 5. Vorteile, Nachteile und Grenzen beider Ansätze

**Relational (PostgreSQL):**

- *Vorteile:* Keine Datenredundanz, FK-Integrität, `GROUP BY`/Joins im
  Datenbankkern sehr effizient (Aggregation in diesem Projekt am
  schnellsten), Updates betreffen nur die geänderten Zeilen, ausgereifte
  Indexstrategien (B-tree).
- *Nachteile:* Komplexe Aggregate brauchen Joins; Lese-API muss
  mehrere Queries koordinieren; stares Schema bremst schnelle
  Modelländerungen.
- *Grenzen:* Beim Auslesen „des Kunden mit allem drum und dran" ist der
  Join-Aufwand spürbar; skaliert horizontal schlechter als
  dokumentenorientierte Ansätze.

**MongoDB embedded:**

- *Vorteile:* Ein Read = komplette Sicht; keine Joins; horizontale
  Skalierung via Sharding möglich; schema-flexibel.
- *Nachteile:* Datenredundanz (hier extrem: Katalog pro Bestellung),
  Teildokument-Updates unmöglich ohne ganzes Dokument neu zu schreiben,
  keine DB-seitige Referenzintegrität, Dokumente haben ein praktisches
  Größenlimit (16 MB pro Dokument), `$unwind`-Aggregation auf großen
  Arrays ist teuer.
- *Grenzen:* Passt nur, wenn das Aggregat wirklich fast immer als Ganzes
  gelesen wird. Ändert sich ein geteilter Datensatz (z. B. der
  Store-Katalog), muss die Änderung in **jedem** Kundendokument nachgezogen
  werden – im Referenzmodell wurde das bewusst vermieden, indem der
  Katalog pro `orderPlacement` eingefroren wurde.

**MongoDB referenziert** (`docs/mongo-referenzmodell.md`) ist die
Mittelvariante: 10 kleine Collections analog zu den relationalen
Tabellen, Joins über `$lookup`. Sie verbindet mongo-typischen
Freiheitsgrad mit relationaler Struktur – und zeigt im Benchmark genau
die erwarteten Trade-offs (schnelles Schreiben kleiner Dokumente,
teures `$lookup` bei Aggregation).

## 6. Einordnung der eigenen Messergebnisse

Die Messungen in `docs/auswertung.md` bestätigen die theoretischen
Erwartungen — mit einer wichtigen Differenzierung nach **Zugriffsmuster**:

- **Insert (100.000 Kunden):** `mongo-ref` am schnellsten (2,8 s),
  PostgreSQL am langsamsten (15 s). Begründung: kleine Dokumente ohne
  FK-Prüfung und ohne Warten auf das Journal vs. 4 Tabellen mit
  Fremdschlüsseln und `synchronous_commit`. Das embedded Modell verliert
  diesen Vorteil (12,6 s), weil ~570 MB redundanter Katalog geschrieben
  werden müssen. → *Referencing profitiert vom mongo-typischen
  Schreibpfad, Embedding nicht.*
- **Find ganzer Kunden (`findAll`, `findByCity`):** embedded MongoDB ist
  bei 100.000 am langsamsten (11,5–12,5 s), weil jedes ~6 KB-Dokument mit
  Katalog gelesen und zerlegt werden muss. `mongo-ref` und PostgreSQL
  führen — die „gesparten Joins" des Embedded-Modells wiegen den
  Dokument-Overhead nicht auf. → *Die theoretische Stärke „ein Read =
  alles" kippt, wenn die Dokumente so groß werden, dass der I/O dominiert.*
- **Find mit Projektion + Sortierung:** PostgreSQL am schnellsten
  (85–86 ms), weil nur schmale Spalten (`id, nickname, city`) gelesen und
  im Index sortiert werden. Mongo-Projektionen lesen trotzdem die großen
  Dokumente; `$lookup`-Hydration bei `mongo-ref` verschlechtert es weiter.
- **Aggregation (`sumOrderTotalsByCity`):** PostgreSQL am schnellsten —
  `GROUP BY` über Joins im Datenbankkern. Mongo embedded muss per
  `$unwind` die Bestell-Arrays der großen Dokumente zerlegen; `mongo-ref`
  traversiert drei Collections per `$lookup`. → *Genau der Grund, warum
  relationale DBs für Auswertungen Standard sind.*
- **Update:** `mongo-ref` am schnellsten, weil nur kleine Dokumente
  geändert werden; embedded muss pro Änderung das große Dokument neu
  schreiben. → *Teildokument-Updates sind der blinde Fleck des
  Embedded-Ansatzes.*
- **Delete mit Filter:** embedded MongoDB am schnellsten — ein Kunde =
  ein Dokument, keine abhängigen Tabellen. Im relationalen Fall fehlten
  Indexe auf den Fremdschlüsseln und das Löschen war um Faktor ~70
  langsamer (Experiment `write-rel-fk-index-*` in `docs/auswertung/`).
  → *Kaskadierendes Löschen über FK-Tabellen ist ein echter relationaler
  Nachteil, der sich aber mit FK-Indizes beheben lässt.*
- **Index-Vergleich:** Indizes helfen nur selektiv (Filter, Sortierung);
  `findAll` profitiert nicht. Bei `mongo-ref` müssen zusätzlich die
  Verknüpfungsfelder (`addressId`, `customerId`, m:n-Join-Keys)
  indiziert werden — das Analogon zu FK-Indizes relational.

**Fazit:** MongoDB embedded gewinnt, wenn das Zugriffsmuster „komplettes
Aggregat lesen/löschen" ist. Es verliert, sobald Dokumente durch
Redundanz groß werden, wenn projiziert/aggregiert oder wenn kleine
Teile geändert werden. PostgreSQL ist bei Auswertungen und
Spaltenprojektionen unschlagbar, MongoDB referenziert ist die stärkste
Variante für schreiben-orientierte Workloads — solange die Joins per
`$lookup` in Grenzen bleiben.

## Quellen

- MongoDB-Dokumentation, Data Modeling: Embedding vs. Referencing —
  <https://www.mongodb.com/docs/manual/data-modeling/#embedding>
- MongoDB-Dokumentation, `$lookup` (Aggregation) —
  <https://www.mongodb.com/docs/manual/reference/operator/aggregation/lookup/>
- MongoDB-Dokumentation, JSON Schema Validation —
  <https://www.mongodb.com/docs/manual/core/schema-validation/>
- PostgreSQL-Dokumentation, Data Types / Indexes —
  <https://www.postgresql.org/docs/current/datatype.html>,
  <https://www.postgresql.org/docs/current/indexes.html>
- MongoDB-Dokumentation, Write Concern (`w:1`, Journal) —
  <https://www.mongodb.com/docs/manual/reference/write-concern/>
- MongoDB-Dokumentation, Document Size Limit (16 MB) —
  <https://www.mongodb.com/docs/manual/reference/limits/>
- Daten für den Testdatensatz: [Datafaker](https://www.datafaker.net/)
  mit Locale `de-AT` (siehe `docs/testdatengenerator.md`)
- MongoDB University / offizielle Blogbeiträge zu Schema Design
  (Pattern: Bucket, Subset, Multi-Document) wurden im Unterricht als
  Referenz genannt; konkrete Umsetzung hier: `docs/mongo-dokumentmodell.md`
