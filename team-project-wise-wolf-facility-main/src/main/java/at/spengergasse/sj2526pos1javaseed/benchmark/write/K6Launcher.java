package at.spengergasse.sj2526pos1javaseed.benchmark.write;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * startet den write benchmark aus dem frontend: die app ruft k6 als eigenen prozess auf
 * (k6 run k6/benchmark.js, MODE=write), GEMESSEN WIRD IN K6 wie beim aufruf über docker compose.
 *
 * - k6 spricht mit dieser app (BASE_URL = localhost) und meldet den lauf hier an,
 *   das frontend sieht ihn also in "Laufzeiten" (WriteRunStore)
 * - immer nur ein k6 prozess gleichzeitig (die läufe leeren dieselben dbs)
 * - die letzten zeilen der k6 ausgabe bleiben für das frontend abrufbar (fehlersuche)
 * - k6 + skripte liegen im docker image (Dockerfile), aus der ide gestartet gibt es meist kein k6
 */
@Slf4j
@Component
public class K6Launcher {

    private static final int LOG_LINES = 200;
    private static final Pattern ANSI = Pattern.compile("\u001B\\[[;\\d]*m");

    private final String binary;
    private final String script;
    private final String workDir;
    private final String baseUrl;

    private Process process;
    private Instant startedAt;
    private Instant finishedAt;
    private Integer exitCode;
    private BenchmarkConfig config;
    private String error;
    private final Deque<String> lines = new ArrayDeque<>();
    private Boolean available;

    public K6Launcher(@Value("${app.k6.binary:k6}") String binary,
                      @Value("${app.k6.script:/app/k6/benchmark.js}") String script,
                      @Value("${app.k6.work-dir:${java.io.tmpdir}/k6-results}") String workDir,
                      @Value("${server.port:8080}") int port) {
        this.binary = binary;
        this.script = script;
        this.workDir = workDir;
        this.baseUrl = "http://localhost:" + port;
    }

    /** startet k6 mit dieser config, IllegalStateException wenn schon einer läuft oder k6 fehlt */
    public synchronized Map<String, Object> start(BenchmarkConfig config) {
        if (process != null && process.isAlive()) {
            throw new IllegalStateException("k6 läuft bereits (gestartet " + startedAt + ")");
        }
        if (!isAvailable()) {
            throw new IllegalStateException("k6 nicht gefunden ('" + binary + "'), backend im container starten "
                    + "(docker compose up -d --build app)");
        }
        File dir = new File(workDir);
        if (!dir.isDirectory() && !dir.mkdirs()) {
            throw new IllegalStateException("arbeitsverzeichnis für k6 kann nicht angelegt werden: " + workDir);
        }

        ProcessBuilder pb = new ProcessBuilder(command()).directory(dir).redirectErrorStream(true);
        pb.environment().putAll(environment(config));

        lines.clear();
        this.config = config;
        this.startedAt = Instant.now();
        this.finishedAt = null;
        this.exitCode = null;
        this.error = null;
        try {
            Process p = pb.start();
            this.process = p;
            Thread reader = new Thread(() -> readOutput(p), "k6-output");
            reader.setDaemon(true);
            reader.start();
        } catch (IOException e) {
            this.process = null;
            this.finishedAt = Instant.now();
            this.error = "k6 konnte nicht gestartet werden: " + e.getMessage();
            throw new IllegalStateException(error, e);
        }
        log.info("k6 gestartet: {}", environment(config));
        return status();
    }

    /** running, exitCode, config und die letzten zeilen der k6 ausgabe */
    public synchronized Map<String, Object> status() {
        Map<String, Object> s = new LinkedHashMap<>();
        s.put("available", isAvailable());
        s.put("running", process != null && process.isAlive());
        s.put("startedAt", startedAt);
        s.put("finishedAt", finishedAt);
        s.put("exitCode", exitCode);
        s.put("error", error);
        s.put("config", config);
        s.put("log", List.copyOf(lines));
        return s;
    }

    List<String> command() {
        return List.of(binary, "run", "--no-color", script);
    }

    /** env vars wie beim aufruf über docker-compose.benchmark.yml */
    Map<String, String> environment(BenchmarkConfig config) {
        Map<String, String> env = new LinkedHashMap<>();
        env.put("BASE_URL", baseUrl);
        // k6 meldet direkt an diese app, keine zweite meldung nötig
        env.put("REPORT_URL", "");
        env.put("K6_SOURCE", "frontend");
        env.put("MODE", "write");
        env.put("OPERATIONS", String.join(",", config.operations()));
        env.put("DATABASES", String.join(",", config.databases()));
        env.put("SCALES", config.scales().stream().map(String::valueOf).collect(Collectors.joining(",")));
        env.put("REPETITIONS", String.valueOf(config.repetitions()));
        env.put("WARMUPS", String.valueOf(config.warmups()));
        env.put("SEED", String.valueOf(config.seed()));
        env.put("CHUNK_SIZE", String.valueOf(config.chunkSize()));
        return env;
    }

    /** k6 vorhanden? einmal "k6 version" ausführen, ergebnis merken */
    synchronized boolean isAvailable() {
        if (available == null) {
            try {
                Process p = new ProcessBuilder(binary, "version").redirectErrorStream(true).start();
                p.getInputStream().readAllBytes();
                available = p.waitFor() == 0;
            } catch (IOException e) {
                available = false;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return available;
    }

    private void readOutput(Process p) {
        try (BufferedReader in = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = in.readLine()) != null) {
                append(ANSI.matcher(line).replaceAll(""));
            }
            int code = p.waitFor();
            synchronized (this) {
                exitCode = code;
                finishedAt = Instant.now();
                if (code != 0) {
                    error = "k6 mit exit code " + code + " beendet (siehe ausgabe)";
                }
            }
            log.info("k6 beendet, exit code {}", code);
        } catch (IOException e) {
            append("ausgabe von k6 nicht lesbar: " + e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private synchronized void append(String line) {
        if (line.isBlank()) {
            return;
        }
        lines.addLast(line);
        while (lines.size() > LOG_LINES) {
            lines.removeFirst();
        }
    }

    /** laufenden k6 prozess beenden (für tests) */
    synchronized void stop() {
        if (process != null) {
            process.destroy();
        }
    }

    /** für tests: aktuelle ausgabe */
    synchronized List<String> output() {
        return new ArrayList<>(lines);
    }
}
