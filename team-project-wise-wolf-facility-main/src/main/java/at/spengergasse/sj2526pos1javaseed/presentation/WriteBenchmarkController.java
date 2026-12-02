package at.spengergasse.sj2526pos1javaseed.presentation;

import at.spengergasse.sj2526pos1javaseed.benchmark.write.BenchmarkConfig;
import at.spengergasse.sj2526pos1javaseed.benchmark.write.K6Launcher;
import at.spengergasse.sj2526pos1javaseed.benchmark.write.WriteOperations;
import at.spengergasse.sj2526pos1javaseed.benchmark.write.WriteRunStore;
import at.spengergasse.sj2526pos1javaseed.benchmark.write.WriteStep;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/**
 * http einstieg für den write benchmark (insert, update, delete). GEMESSEN WIRD IN K6 (k6/write.js),
 * die app führt nur die einzelnen schritte aus und hebt die ergebnisse für das frontend auf.
 *
 * <pre>
 * schritte (body = WriteStep), k6 ruft pro messung alle drei hintereinander auf:
 * POST /tests/write/prepare     nicht gemessen: db leeren, ggf. datensatz neu einfügen
 * POST /tests/write/execute     von k6 gemessen: nur die operation -> {"affected": n}
 * POST /tests/write/verify      nicht gemessen: db zustand prüfen -> {"records": n, "storageBytes": b|null}, fehler -> 409
 * GET  /tests/write/ping        leerer request, k6 misst damit den http anteil (baseline)
 * GET  /tests/write/environment?databases=rel,mongo   db versionen + durability
 * POST /tests/write/finish      {"databases": [...]} json-schema wiederherstellen, datensatz freigeben
 *
 * läufe (von k6 gemeldet, nur im speicher):
 * POST /tests/write/runs        body = BenchmarkConfig (alles optional) -> normalisiert, id, status RUNNING
 * PUT  /tests/write/runs/{id}   aktueller stand von k6 (messungen, statistik, status, csv)
 * POST /tests/write/runs/abort  k6 wurde abgebrochen: laufende läufe -> ABORTED, json-schema wiederherstellen
 * GET  /tests/write             alle läufe, neueste zuerst
 * GET  /tests/write/{id}        ein lauf als json
 * GET  /tests/write/{id}/measurements.csv | summary.csv
 *
 * k6 aus dem frontend starten (K6Launcher, k6 läuft als prozess im app container):
 * GET  /tests/write/cloud       {"available": true|false} = cloud datenbank konfiguriert (ziele *-cloud)
 * POST /tests/write/k6          body = BenchmarkConfig -> startet "k6 run" (MODE=write), 202; läuft schon einer -> 409
 * GET  /tests/write/k6          läuft k6?, exit code, letzte zeilen der k6 ausgabe
 * </pre>
 *
 * LEERT die gewählten dbs, deshalb nur mit app.testdata.endpoint-enabled=true vorhanden
 * (gleicher schalter wie /tests/testdata, default false). die host allowlist gilt zusätzlich.
 */
@RestController
@RequestMapping("/tests/write")
@ConditionalOnProperty(name = "app.testdata.endpoint-enabled", havingValue = "true")
public class WriteBenchmarkController {

    private static final String CSV = "text/csv;charset=UTF-8";

    private final WriteOperations operations;
    private final WriteRunStore store;
    private final K6Launcher k6;

    public WriteBenchmarkController(WriteOperations operations, WriteRunStore store, K6Launcher k6) {
        this.operations = operations;
        this.store = store;
        this.k6 = k6;
    }

    // ---------- k6 aus dem frontend starten ----------

    @PostMapping("/k6")
    public ResponseEntity<Map<String, Object>> startK6(@RequestBody(required = false) BenchmarkConfig config) {
        BenchmarkConfig c = config != null ? config : BenchmarkConfig.defaults();
        operations.assertAvailable(c);
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(k6.start(c));
    }

    /** ist eine cloud datenbank konfiguriert? (frontend zeigt die *-cloud ziele nur dann) */
    @GetMapping("/cloud")
    public Map<String, Boolean> cloud() {
        return Map.of("available", operations.cloudAvailable());
    }

    @GetMapping("/k6")
    public Map<String, Object> k6Status() {
        return k6.status();
    }

    // ---------- schritte ----------

    @PostMapping("/prepare")
    public Map<String, Object> prepare(@RequestBody WriteStep step) {
        return operations.prepare(step);
    }

    @PostMapping("/execute")
    public Map<String, Long> execute(@RequestBody WriteStep step) {
        return Map.of("affected", operations.execute(step));
    }

    @PostMapping("/verify")
    public Map<String, Object> verify(@RequestBody WriteStep step) {
        return operations.verify(step);
    }

    @GetMapping("/ping")
    public ResponseEntity<Void> ping() {
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/environment")
    public Map<String, String> environment(@RequestParam(required = false) List<String> databases) {
        return operations.describeEnvironment(new BenchmarkConfig(null, databases, null, null, null, null, null));
    }

    public record FinishRequest(List<String> databases) {
    }

    @PostMapping("/finish")
    public ResponseEntity<Void> finish(@RequestBody(required = false) FinishRequest request) {
        operations.finish(request == null || request.databases() == null ? List.of() : request.databases());
        return ResponseEntity.noContent().build();
    }

    // ---------- läufe ----------

    @PostMapping("/runs")
    public ResponseEntity<Map<String, Object>> createRun(@RequestBody(required = false) BenchmarkConfig config) {
        BenchmarkConfig c = config != null ? config : BenchmarkConfig.defaults();
        operations.assertAvailable(c);
        return ResponseEntity.status(HttpStatus.CREATED).body(store.create(c));
    }

    @PutMapping("/runs/{id}")
    public ResponseEntity<Map<String, Object>> updateRun(@PathVariable long id, @RequestBody Map<String, Object> update) {
        return ResponseEntity.of(store.update(id, update));
    }

    /** von k6 nach einem abbruch (strg+c) aufgerufen, siehe handleSummary in k6/benchmark.js */
    @PostMapping("/runs/abort")
    public Map<String, Integer> abortRuns() {
        int aborted = store.abortRunning("k6 wurde abgebrochen, bis dahin gemessene Werte bleiben erhalten");
        // im hintergrund: ein gerade laufender schritt (z. b. insert mit 100.000 kunden) blockiert
        // WriteOperations bis er fertig ist, k6 soll darauf nicht warten müssen
        CompletableFuture.runAsync(() -> operations.finish(BenchmarkConfig.SUPPORTED_DATABASES));
        return Map.of("aborted", aborted);
    }

    @GetMapping
    public List<Map<String, Object>> all() {
        return store.all();
    }

    @GetMapping("/{id}")
    public ResponseEntity<Map<String, Object>> get(@PathVariable long id) {
        return ResponseEntity.of(store.get(id));
    }

    @GetMapping(value = "/{id}/measurements.csv", produces = CSV)
    public ResponseEntity<String> measurementsCsv(@PathVariable long id) {
        return ResponseEntity.of(store.measurementsCsv(id));
    }

    @GetMapping(value = "/{id}/summary.csv", produces = CSV)
    public ResponseEntity<String> summaryCsv(@PathVariable long id) {
        return ResponseEntity.of(store.summaryCsv(id));
    }

    // ---------- fehler ----------

    /** ungültiger schritt / ungültige config -> 400, es wird nichts gelöscht */
    @ExceptionHandler({IllegalArgumentException.class, HttpMessageNotReadableException.class})
    public ResponseEntity<Map<String, String>> badRequest(Exception e) {
        return ResponseEntity.badRequest().body(Map.of("error", rootMessage(e)));
    }

    /** prüfung fehlgeschlagen, execute ohne prepare, host nicht erlaubt -> 409 */
    @ExceptionHandler(IllegalStateException.class)
    public ResponseEntity<Map<String, String>> conflict(Exception e) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("error", rootMessage(e)));
    }

    private static String rootMessage(Throwable e) {
        Throwable cause = e;
        while (cause.getCause() != null) {
            cause = cause.getCause();
        }
        return String.valueOf(cause.getMessage());
    }
}
