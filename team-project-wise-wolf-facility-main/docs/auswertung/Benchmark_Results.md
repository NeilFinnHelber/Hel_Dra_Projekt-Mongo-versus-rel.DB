# Benchmark-Laufbericht (kleine Skalen)

GITHUB Link: https://github.com/NeilFinnHelber/Hel_Dra_Projekt-Mongo-versus-rel.DB


## 1. Write-Benchmark (`MODE=write`)



### Insert (Batch)

| Datensätze | PostgreSQL (rel) (ms) | Mongo embedded (ms) | Mongo embedded + Schema (ms) | Mongo referenziert (ms) |
|---:|---:|---:|---:|---:|
| 100 | 56,3 | 27,4 | 27,4 | 20,5 |
| 1.000 | 220 | 157 | 239 | 56,4 |
| 10.000 | 2.046 | 2.027 | 2.239 | 401 |


### Insert einzeln (insertOne)

| Datensätze | PostgreSQL (rel) (ms) | Mongo embedded (ms) | Mongo embedded + Schema (ms) | Mongo referenziert (ms) |
|---:|---:|---:|---:|---:|
| 100 | 461 | 145 | 126 | 188 |
| 1.000 | 10.300 | 868 | 773 | 1.188 |
| 10.000 | 49.536 | 9.156 | 9.479 | 11.907 |


### Update mit Filter

| Datensätze | PostgreSQL (rel) (ms) | Mongo embedded (ms) | Mongo embedded + Schema (ms) | Mongo referenziert (ms) |
|---:|---:|---:|---:|---:|
| 100 | 9,6 | 2,3 | 3,2 | 3,1 |
| 1.000 | 8,9 | 8,6 | 9,3 | 7,3 |
| 10.000 | 83,3 | 143 | 209 | 52,0 |


### Update ohne Filter

| Datensätze | PostgreSQL (rel) (ms) | Mongo embedded (ms) | Mongo embedded + Schema (ms) | Mongo referenziert (ms) |
|---:|---:|---:|---:|---:|
| 100 | 4,1 | 3,6 | 3,9 | 1,6 |
| 1.000 | 21,3 | 20,6 | 28,5 | 9,1 |
| 10.000 | 200 | 281 | 323 | 81,3 |


### Delete mit Filter

| Datensätze | PostgreSQL (rel) (ms) | Mongo embedded (ms) | Mongo embedded + Schema (ms) | Mongo referenziert (ms) |
|---:|---:|---:|---:|---:|
| 100 | 10,3 | 1,4 | 1,5 | 6,7 |
| 1.000 | 85,4 | 3,7 | 3,2 | 25,0 |
| 10.000 | 5.859 | 30,6 | 28,4 | 197 |


### Speicherbedarf nach Insert (`storageBytes`)

| Datensätze | PostgreSQL (rel) | Mongo embedded | Mongo embedded + Schema | Mongo referenziert |
|---:|---:|---:|---:|---:|
| 100 | 440,0 KB | 560,7 KB | 560,7 KB | 130,2 KB |
| 1.000 | 1,2 MB | 5,8 MB | 5,8 MB | 917,4 KB |
| 10.000 | 8,1 MB | 57,2 MB | 57,2 MB | 8,5 MB |



### insertOne vs. insertMany

| Datenbank | Skala | Batch (insert) (ms) | Einzeln (insert-one) (ms) | Faktor |
|---|---:|---:|---:|---:|
| PostgreSQL (rel) | 100 | 56,3 | 461 | 8.2× |
| Mongo embedded | 100 | 27,4 | 145 | 5.3× |
| Mongo embedded + Schema | 100 | 27,4 | 126 | 4.6× |
| Mongo referenziert | 100 | 20,5 | 188 | 9.1× |
| PostgreSQL (rel) | 1000 | 220 | 10.300 | 46.8× |
| Mongo embedded | 1000 | 157 | 868 | 5.5× |
| Mongo embedded + Schema | 1000 | 239 | 773 | 3.2× |
| Mongo referenziert | 1000 | 56,4 | 1.188 | 21.1× |
| PostgreSQL (rel) | 10000 | 2.046 | 49.536 | 24.2× |
| Mongo embedded | 10000 | 2.027 | 9.156 | 4.5× |
| Mongo embedded + Schema | 10000 | 2.239 | 9.479 | 4.2× |
| Mongo referenziert | 10000 | 401 | 11.907 | 29.7× |



## 2. Query-Vergleich (`MODE=compare`)


### Skala 100 — ohne Index

| Operation | rel (ms) | mongo (ms) | mongo-ref (ms) |
|---|---:|---:|---:|
| Find ohne Filter | 453 | 1.660 | 147 |
| Find mit Filter (Stadt) | 22,0 | 21,0 | 250 |
| Filter + Projektion | 2,0 | 7,0 | 204 |
| Filter + Projektion + Sortierung | 2,0 | 7,0 | 217 |
| Aggregation (Umsatz je Stadt) | 25,0 | 30,0 | 1.259 |


### Skala 100 — mit Index

| Operation | rel (ms) | mongo (ms) | mongo-ref (ms) |
|---|---:|---:|---:|
| Find ohne Filter | 343 | 1.751 | 152 |
| Find mit Filter (Stadt) | 17,0 | 15,0 | 255 |
| Filter + Projektion | 2,0 | 1,0 | 223 |
| Filter + Projektion + Sortierung | 1,0 | 2,0 | 220 |
| Aggregation (Umsatz je Stadt) | 10,0 | 22,0 | 1.317 |


### Skala 1000 — ohne Index

| Operation | rel (ms) | mongo (ms) | mongo-ref (ms) |
|---|---:|---:|---:|
| Find ohne Filter | 432 | 1.822 | 264 |
| Find mit Filter (Stadt) | 98,0 | 223 | 282 |
| Filter + Projektion | 4,0 | 11,0 | 283 |
| Filter + Projektion + Sortierung | 4,0 | 18,0 | 290 |
| Aggregation (Umsatz je Stadt) | 12,0 | 30,0 | 1.367 |


### Skala 1000 — mit Index

| Operation | rel (ms) | mongo (ms) | mongo-ref (ms) |
|---|---:|---:|---:|
| Find ohne Filter | 323 | 1.891 | 144 |
| Find mit Filter (Stadt) | 33,0 | 143 | 276 |
| Filter + Projektion | 3,0 | 4,0 | 282 |
| Filter + Projektion + Sortierung | 3,0 | 36,0 | 321 |
| Aggregation (Umsatz je Stadt) | 13,0 | 32,0 | 1.471 |


### Skala 10000 — ohne Index

| Operation | rel (ms) | mongo (ms) | mongo-ref (ms) |
|---|---:|---:|---:|
| Find ohne Filter | 571 | 3.309 | 266 |
| Find mit Filter (Stadt) | 302 | 1.483 | 801 |
| Filter + Projektion | 13,0 | 24,0 | 588 |
| Filter + Projektion + Sortierung | 16,0 | 42,0 | 606 |
| Aggregation (Umsatz je Stadt) | 18,0 | 46,0 | 2.458 |


### Skala 10000 — mit Index

| Operation | rel (ms) | mongo (ms) | mongo-ref (ms) |
|---|---:|---:|---:|
| Find ohne Filter | 523 | 2.882 | 354 |
| Find mit Filter (Stadt) | 365 | 1.842 | 826 |
| Filter + Projektion | 12,0 | 29,0 | 614 |
| Filter + Projektion + Sortierung | 15,0 | 57,0 | 713 |
| Aggregation (Umsatz je Stadt) | 34,0 | 70,0 | 2.454 |


## 3. Einzel-Lauf `/tests/run` (rel, Skala 10.000, mit Index)


| Operation | Zeit (ms) |
|---|---:|
| Insert (Batch) | 3.883 |
| Find ohne Filter | 52,0 |
| Find mit Filter | 43,0 |
| Filter + Projektion | 3,0 |
| Filter + Projektion + Sortierung | 8,0 |
| Update mit Filter | 38,0 |
| Update ohne Filter | 302 |
| Delete mit Filter | 33.748 |


## 4. CRUD-Lasttest (`MODE=crud`)

| Metrik | Wert |
|---|---:|
| Requests gesamt | 5.515 |
| Checks bestanden | 7.721 / 7.721 (100 %) |
| Fehlgeschlagene Requests | 0 |
| Requests/s | ~183 |
| Ø Latenz (ms) | 6,81 |
| p90 / p95 Latenz (ms) | 10,48 / 13,77 |
| Datenvolumen | 72 MB empfangen |


