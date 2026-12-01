package at.spengergasse.sj2526pos1javaseed.benchmark.write;

import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * ablage der write benchmark läufe, die k6 meldet (nur im speicher, wie bei /tests/results)
 *
 * die app misst und rechnet hier nichts: k6 legt einen lauf an (POST /tests/write/runs),
 * schickt nach jeder messung den aktuellen stand (PUT /tests/write/runs/{id}) und am ende
 * statistik + csv. das frontend liest die läufe über GET /tests/write und zeigt sie an.
 *
 * report felder (von k6 befüllt): status, completedSteps, error, environment, measurements,
 * summaries, baseline, finishedAt. id, startedAt, config und totalSteps legt die app an,
 * k6 kann sie nicht überschreiben.
 *
 * abgebrochene läufe (strg+c, container gestoppt) dürfen nicht ewig RUNNING bleiben, sonst sperrt
 * das frontend die start-buttons:
 * - k6 meldet einen abbruch selbst (handleSummary -> POST /tests/write/runs/abort -> abortRunning)
 * - fallback: keine meldung von k6 seit STALE_AFTER -> ABORTED (längster schritt ohne meldung ist
 *   eine einzelne operation, z. b. rel delete bei 100.000 kunden ~6 min)
 */
@Component
public class WriteRunStore {

    /** von der app vergeben, per PUT nicht änderbar */
    private static final Set<String> FIXED = Set.of("id", "startedAt", "config", "totalSteps");

    static final Duration STALE_AFTER = Duration.ofMinutes(15);

    private final Map<Long, Run> runs = new ConcurrentHashMap<>();
    private final AtomicLong ids = new AtomicLong();
    private final Clock clock;

    public WriteRunStore() {
        this(Clock.systemUTC());
    }

    WriteRunStore(Clock clock) {
        this.clock = clock;
    }

    private static final class Run {
        final Map<String, Object> report = new LinkedHashMap<>();
        volatile String measurementsCsv;
        volatile String summaryCsv;
        volatile Instant lastUpdate;
    }

    /** neuer lauf mit normalisierter config, status RUNNING */
    public Map<String, Object> create(BenchmarkConfig config) {
        Run run = new Run();
        long id = ids.incrementAndGet();
        run.report.put("id", id);
        run.lastUpdate = clock.instant();
        run.report.put("startedAt", run.lastUpdate.toString());
        run.report.put("status", "RUNNING");
        run.report.put("config", config);
        run.report.put("totalSteps", config.totalSteps());
        run.report.put("completedSteps", 0);
        run.report.put("error", null);
        run.report.put("environment", Map.of());
        run.report.put("measurements", List.of());
        run.report.put("summaries", List.of());
        runs.put(id, run);
        return snapshot(run);
    }

    /**
     * übernimmt den stand von k6; measurementsCsv / summaryCsv werden getrennt abgelegt
     * (download über eigene endpoints), alle anderen felder landen im report
     */
    public Optional<Map<String, Object>> update(long id, Map<String, Object> update) {
        Run run = runs.get(id);
        if (run == null) {
            return Optional.empty();
        }
        synchronized (run) {
            run.lastUpdate = clock.instant();
            update.forEach((key, value) -> {
                switch (key) {
                    case "measurementsCsv" -> run.measurementsCsv = value == null ? null : value.toString();
                    case "summaryCsv" -> run.summaryCsv = value == null ? null : value.toString();
                    default -> {
                        if (!FIXED.contains(key)) {
                            run.report.put(key, value);
                        }
                    }
                }
            });
        }
        return Optional.of(snapshot(run));
    }

    /**
     * alle laufenden läufe als ABORTED markieren (k6 wurde abgebrochen)
     * @return anzahl betroffener läufe
     */
    public int abortRunning(String reason) {
        int n = 0;
        for (Run run : runs.values()) {
            synchronized (run) {
                if ("RUNNING".equals(run.report.get("status"))) {
                    abort(run, reason);
                    n++;
                }
            }
        }
        return n;
    }

    private void abort(Run run, String reason) {
        run.report.put("status", "ABORTED");
        run.report.put("error", reason);
        run.report.put("finishedAt", clock.instant().toString());
    }

    public Optional<Map<String, Object>> get(long id) {
        return Optional.ofNullable(runs.get(id)).map(this::snapshot);
    }

    /** alle läufe seit dem backend start, neueste zuerst */
    public List<Map<String, Object>> all() {
        return runs.entrySet().stream()
                .sorted(Map.Entry.<Long, Run>comparingByKey(Comparator.reverseOrder()))
                .map(e -> snapshot(e.getValue()))
                .toList();
    }

    public Optional<String> measurementsCsv(long id) {
        return Optional.ofNullable(runs.get(id)).map(r -> r.measurementsCsv);
    }

    public Optional<String> summaryCsv(long id) {
        return Optional.ofNullable(runs.get(id)).map(r -> r.summaryCsv);
    }

    private Map<String, Object> snapshot(Run run) {
        synchronized (run) {
            if ("RUNNING".equals(run.report.get("status"))
                    && run.lastUpdate.plus(STALE_AFTER).isBefore(clock.instant())) {
                abort(run, "keine Meldung von k6 seit " + STALE_AFTER.toMinutes()
                        + " Minuten, Lauf vermutlich abgebrochen");
            }
            return new LinkedHashMap<>(run.report);
        }
    }
}
