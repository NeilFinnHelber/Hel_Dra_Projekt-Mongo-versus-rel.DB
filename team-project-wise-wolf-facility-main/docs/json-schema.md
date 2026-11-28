# JSON-Schema-Validierung in MongoDB (Issue #16)

Die Collection `customers` (embedded Modell) hat einen `$jsonSchema`-Validator
(`validationLevel: strict`, `validationAction: error`). Ungültige Inserts/Updates lehnt MongoDB mit
Fehler 121 (`Document failed validation`) ab.

- **Schema:** `src/main/resources/nosql/customers.schema.json` – Pflichtfelder `_id, nickname, email,
  firstName, lastName, permission, address`; Typen (Strings, Zahlen, Arrays); `permission` nur
  `Customer | Employee | Admin`; `address.city` Pflicht; Billings (`cardNumber`, `cvv` als Zahl) und
  Bestellungen (`order.orderId`, `order.totalAmount`) grob geprüft.
- **Aktiv:** beim App-Start (`MongoSchemaInitializer`, Schalter `app.mongodb.schema-validation`,
  Default `true`). Der Testdatengenerator behält das Schema beim Leeren, der Write-Benchmark stellt es
  nach jedem Lauf wieder her. Anzeigen: `GET /tests/schema` bzw. Frontend-Karte „JSON-Schema“.
- **Verletzungs-Tests** (grün = abgelehnt): `CustomerSchemaCheck` auf einer temporären Collection –
  gültiges Dokument wird angenommen; fehlendes Pflichtfeld, falscher Typ, ungültige Rolle, Adresse ohne
  Stadt, falscher Typ im Array werden abgelehnt.
  - JUnit: `nosql/CustomerSchemaTest` gegen echtes MongoDB 7 (Testcontainers, Docker nötig), prüft
    zusätzlich, dass echte Generator-Dokumente das Schema erfüllen und Updates ebenfalls geprüft werden.
  - Live: `POST /tests/schema` bzw. Button „Validierung testen“ im Frontend.
- **Laufzeitvergleich mit/ohne Schema:** Write-Benchmark mit den Zielen `mongo` (ohne Validator) und
  `mongo-schema` (mit Validator), z. B.
  `MODE=write DATABASES=mongo,mongo-schema` bzw. im Frontend „mongo mit Schema“ auswählen.
  Erste Messung (1.000 Kunden): Insert ~132 ms ohne vs. ~171 ms mit Schema.
- **Auswirkung:** alle Mongo-Schreibzugriffe werden geprüft, auch `/items` (Verletzung → HTTP 400)
  und der Query-Benchmark (`BenchmarkRunner`, dessen Daten das Schema erfüllen).
- Hinweis: `testcontainers.version` wurde auf 1.21.4 angehoben (1.20.x funktioniert nicht mit Docker 29).
