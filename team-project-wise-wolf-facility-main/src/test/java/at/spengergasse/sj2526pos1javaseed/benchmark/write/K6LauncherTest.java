package at.spengergasse.sj2526pos1javaseed.benchmark.write;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** start von k6 aus der app, ohne echtes k6 (echo statt k6) */
class K6LauncherTest {

    @TempDir
    Path dir;

    private static final BenchmarkConfig CONFIG =
            new BenchmarkConfig(List.of("insert", "delete-filter"), List.of("rel", "mongo"), List.of(100, 1000), 3, 1, 7L, 500);

    @Test
    void environment_matches_the_k6_parameters() {
        Map<String, String> env = new K6Launcher("k6", "/app/k6/benchmark.js", dir.toString(), 8080).environment(CONFIG);

        assertThat(env)
                .containsEntry("BASE_URL", "http://localhost:8080")
                .containsEntry("REPORT_URL", "")
                .containsEntry("K6_SOURCE", "frontend")
                .containsEntry("MODE", "write")
                .containsEntry("OPERATIONS", "insert,delete-filter")
                .containsEntry("DATABASES", "rel,mongo")
                .containsEntry("SCALES", "100,1000")
                .containsEntry("REPETITIONS", "3")
                .containsEntry("WARMUPS", "1")
                .containsEntry("SEED", "7")
                .containsEntry("CHUNK_SIZE", "500");
    }

    @Test
    void missing_binary_is_reported_and_nothing_starts() {
        K6Launcher launcher = new K6Launcher("k6-gibt-es-nicht", "script.js", dir.toString(), 8080);

        assertThat(launcher.status()).containsEntry("available", false).containsEntry("running", false);
        assertThatThrownBy(() -> launcher.start(CONFIG))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("k6 nicht gefunden");
    }

    @Test
    @EnabledOnOs({OS.LINUX, OS.MAC})
    void runs_the_process_and_keeps_its_output() throws Exception {
        // "echo run --no-color script.js" statt k6: beendet sich sofort mit exit code 0
        K6Launcher launcher = new K6Launcher("echo", "script.js", dir.resolve("out").toString(), 8080);

        Map<String, Object> started = launcher.start(CONFIG);
        assertThat(started).containsEntry("available", true).containsEntry("config", CONFIG);

        for (int i = 0; i < 100 && launcher.status().get("exitCode") == null; i++) {
            Thread.sleep(50);
        }
        Map<String, Object> status = launcher.status();
        assertThat(status).containsEntry("running", false).containsEntry("exitCode", 0).containsEntry("error", null);
        assertThat(launcher.output()).containsExactly("run --no-color script.js");
        assertThat(dir.resolve("out")).isDirectory();
    }

    @Test
    @EnabledOnOs({OS.LINUX, OS.MAC})
    void only_one_k6_at_a_time() {
        // "sleep 5" statt k6: läuft lange genug für den zweiten start
        K6Launcher launcher = new K6Launcher("sleep", "5", dir.toString(), 8080) {
            @Override List<String> command() {
                return List.of("sleep", "5");
            }

            @Override synchronized boolean isAvailable() {
                return true;
            }
        };
        launcher.start(CONFIG);
        try {
            assertThat(launcher.status()).containsEntry("running", true);
            assertThatThrownBy(() -> launcher.start(CONFIG))
                    .isInstanceOf(IllegalStateException.class).hasMessageContaining("läuft bereits");
        } finally {
            launcher.stop();
        }
    }
}
