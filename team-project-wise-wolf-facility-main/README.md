[![Review Assignment Due Date](https://classroom.github.com/assets/deadline-readme-button-22041afd0340ce965d47ae6ef1cefeee28c7c493a6346c4f15d667ab976d596c.svg)](https://classroom.github.com/a/PFQW70f3)


To start:
docker compose up
run: sj2526JavaSeedApplication
in a chosen browser go to: http://localhost:8080/

## Benchmarks ausführen (k6)

```
docker compose -f docker-compose.yml -f docker-compose.benchmark.yml run --rm k6
```

Startet DBs + eine Benchmark-App und führt k6 im Docker-Netzwerk aus (Default `MODE=insert`,
`MODE=write` = Insert, Update mit/ohne Filter, Delete mit Filter; andere Modi über `MODE=benchmark|compare|crud`).
Beim Write-Benchmark misst k6 jede Operation selbst (`k6/write.js`). Ergebnisse in `benchmark-results/`,
die Läufe erscheinen zusätzlich im Frontend, wenn `docker compose up` läuft.
Im Frontend lässt sich der Write-Benchmark auch direkt starten (das Backend ruft dann k6 auf).
Ein normales `docker compose up` startet k6 nicht. Details: `docs/write-benchmark.md`.

## Dokumentation

- `docs/theorie.md` — schriftlicher Theorieteil (relational vs. MongoDB, eigene Ergebnisse)
- `docs/auswertung.md` — alle Messergebnisse und Fazit
- `docs/mongo-dokumentmodell.md`, `docs/mongo-referenzmodell.md` — die beiden MongoDB-Modelle
- `docs/mongo-objectmapper.md` — warum Sync Driver + Jackson-Mapper (`MongoMapperBenefitTest`)
