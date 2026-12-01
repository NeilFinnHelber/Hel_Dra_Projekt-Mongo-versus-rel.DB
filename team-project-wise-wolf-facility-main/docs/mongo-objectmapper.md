# Warum der ObjectMapper? (MongoDB Sync Driver)

Der MongoDB-Sync-Driver liefert Rohdaten als `org.bson.Document` — also
verschachtelte `Map`-Strukturen mit BSON-Typen (`String`, `Long`,
`Integer`, `List`, `Document`, `Date`, …). Wer direkt darauf zugreift,
muss jeden Feldzugriff von Hand typisieren und konvertieren.

Dieses Projekt geht den anderen Weg: `CustomerDocument` (Java-Record)
→ Jackson `ObjectMapper` → JSON → `Document.parse()` beim Schreiben und
`bson.toJson()` → `objectMapper.readValue()` beim Lesen
(`MongoCustomerRepository.toDocument` / `toDocumentModel`).

## Das Problem an einem Beispiel

Vier „gleiche" Kunden in BSON — drei im normalen Format, einer mit
„schlimmen" Typen (Datum als Array `[2021,3,1,10,0]` statt ISO-String,
Betrag als `String` statt Zahl, `_id` als `String` statt Zahl):

| Feld | Rohzugriff auf BSON (`doc.get(...)`) | Nach dem Mapper (`CustomerDocument`) |
|---|---|---|
| `_id` | `String` `"44"` | `Long` `44` |
| `order.orderDate` | `List<Integer>` `[2021,3,1,10,0]` | `LocalDateTime` `2021-03-01T10:00` |
| `order.totalAmount` | `String` `"19.99"` | `BigDecimal` `19.99` |
| `orderPlacements[].orderDate` | `String` | `LocalDate` `2021-03-01` |

Ohne Mapper müsste man für jeden dieser Fälle selbst konvertieren
(`Long.parseLong`, `LocalDateTime.parse`, `new BigDecimal`, …) — und
das in jedem Repository, bei jedem Feld, bei jedem Aufruf.

## Was der Mapper konkret leistet

1. **Typisierung:** Java-Records mit `LocalDate`, `LocalDateTime`,
   `BigDecimal`, `Long` — das Modell ist compile-time geprüft, keine
   `instanceof`-Ketten.
2. **Koersion:** der „seltsame" Datensatz kommt identisch an wie die
   drei normalen — String→Long, String→BigDecimal, Array→LocalDateTime.
   Daten aus Imports/Schnittstellen mit abweichenden Formaten werden
   an der Grenze normalisiert.
3. **Ignorieren unbekannter Felder:** `@JsonIgnoreProperties(ignoreUnknown = true)`
   → ältere App-Versionen lesen neue BSON-Felder, ohne zu crashen
   (forward compatibility).
4. **Ein Mapping für alle Pfade:** `find`, `findByCity`, Aggregation,
   `/items`-CRUD — derselbe `ObjectMapper`, keine specials.
5. **Jackson ist ohnehin im Projekt:** Spring Boot bringt den
   `JavaTimeModule`-ObjectMapper mit, `jackson-datatype-jsr310`
   ist über `spring-boot-starter-json` enthalten — kein Zusatzaufwand.

## Grenzen (ehrlich)

- Der Mapper kann **keine** BSON-Spezialtypen abbilden, die es in
  `CustomerDocument` nicht gibt (z. B. `ObjectId`, `Decimal128`,
  Binärdaten) — hier ist bewusst das nummerische `_id`-Schema gewählt.
- `bson.toJson()` erzeugt JSON; BSON-spezifische Typen gehen dabei
  verloren. Für das dokumentenorientierte Frontend-Modell ist das
  unkritisch, weil das Modell eh JSON-/REST-zentriert ist.
- Der Umweg POJO→JSON→BSON kostet etwas CPU — im Benchmark ist das
  unter "nicht gemessen" verbucht (`docs/write-benchmark.md`), da es
  pro Datensatz konstant und nicht DB-abhängig ist.

## Test

`src/test/java/.../nosql/MongoMapperBenefitTest.java` demonstriert den
Vergleich live: roher BSON-Zugriff zeigt die unhandlichen Typen,
dieselben Dokumente durch den Mapper-Pfad kommen sauber und typisiert
an — ohne laufende Mongo-Instanz.
