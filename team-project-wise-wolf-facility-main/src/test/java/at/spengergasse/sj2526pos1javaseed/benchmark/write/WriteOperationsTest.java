package at.spengergasse.sj2526pos1javaseed.benchmark.write;

import at.spengergasse.sj2526pos1javaseed.nosql.CloudMongo;
import at.spengergasse.sj2526pos1javaseed.nosql.MongoCustomerRepository;
import at.spengergasse.sj2526pos1javaseed.nosql.ref.MongoReferencedRepository;
import at.spengergasse.sj2526pos1javaseed.testdata.TestDataService;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoDatabase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

/**
 * die schritte prepare / execute / verify ohne datenbank: die db arbeit wird
 * überschrieben und nur aufgezeichnet. gemessen wird in k6, hier geht es um
 * reihenfolge, schutz (allowlist, prepare vor execute) und den datensatz
 */
class WriteOperationsTest {

    private TestDataService guard;

    @BeforeEach
    void setUp() {
        guard = mock(TestDataService.class);
    }

    /** WriteOperations mit aufgezeichneten statt echten db schritten */
    class RecordingOperations extends WriteOperations {
        final List<String> calls = new ArrayList<>();
        final List<BenchmarkDataset> datasets = new ArrayList<>();
        String failOnCheckDb;

        RecordingOperations() {
            super(guard, mock(JdbcTemplate.class), mock(PlatformTransactionManager.class), mock(MongoClient.class),
                    mock(MongoDatabase.class), mock(MongoCustomerRepository.class),
                    mock(MongoReferencedRepository.class), mock(CloudMongo.class));
        }

        @Override void wipeAndLoad(String op, String db, BenchmarkDataset ds) {
            calls.add("prepare:" + op + ":" + db + ":" + ds.scale());
            datasets.add(ds);
        }

        @Override long run(String op, String db, BenchmarkDataset ds) {
            calls.add("execute:" + op + ":" + db + ":" + ds.scale());
            datasets.add(ds);
            return ds.scale();
        }

        @Override long check(String op, String db, BenchmarkDataset ds, long affected) {
            calls.add("verify:" + op + ":" + db + ":" + affected);
            if (db.equals(failOnCheckDb)) {
                throw new IllegalStateException("zu wenige datensätze");
            }
            return ds.scale();
        }

        @Override Long storageBytes(String db) {
            calls.add("storage:" + db);
            return 4096L;
        }
    }

    private static WriteStep step(String op, String db, int scale) {
        return new WriteStep(op, db, scale);
    }

    private static WriteStep verifyStep(String op, String db, int scale, long affected) {
        return new WriteStep(op, db, scale, null, null, affected);
    }

    @Test
    void prepare_execute_verify_use_the_same_dataset() {
        RecordingOperations o = new RecordingOperations();
        Map<String, Object> info = o.prepare(step("update-all", "mongo", 10));
        long affected = o.execute(step("update-all", "mongo", 10));
        Map<String, Object> result = o.verify(verifyStep("update-all", "mongo", 10, affected));

        assertThat(o.calls).containsExactly("prepare:update-all:mongo:10", "execute:update-all:mongo:10",
                "verify:update-all:mongo:10");
        assertThat(affected).isEqualTo(10);
        // kein insert -> kein speicher
        assertThat(result).containsEntry("records", 10L).containsEntry("storageBytes", null);
        assertThat(o.datasets.get(0)).isSameAs(o.datasets.get(1));
        assertThat(info).containsEntry("scale", 10).containsKeys("filterCity", "filterCustomers");
        verify(guard).assertTargetsAllowed(false, true);
    }

    @Test
    void insert_variants_report_storage_after_verify() {
        RecordingOperations o = new RecordingOperations();
        for (String op : List.of("insert", "insert-one")) {
            o.prepare(step(op, "mongo-ref", 10));
            o.execute(step(op, "mongo-ref", 10));
            assertThat(o.verify(verifyStep(op, "mongo-ref", 10, 10)))
                    .containsEntry("records", 10L).containsEntry("storageBytes", 4096L);
        }
        assertThat(o.calls).containsExactly(
                "prepare:insert:mongo-ref:10", "execute:insert:mongo-ref:10", "verify:insert:mongo-ref:10",
                "storage:mongo-ref",
                "prepare:insert-one:mongo-ref:10", "execute:insert-one:mongo-ref:10",
                "verify:insert-one:mongo-ref:10", "storage:mongo-ref");
    }

    @Test
    void storage_failure_does_not_fail_verify() {
        RecordingOperations o = new RecordingOperations() {
            @Override Long storageBytes(String db) {
                throw new IllegalStateException("collStats nicht erlaubt");
            }
        };
        o.prepare(step("insert", "rel", 10));
        o.execute(step("insert", "rel", 10));
        assertThat(o.verify(verifyStep("insert", "rel", 10, 10)))
                .containsEntry("records", 10L).containsEntry("storageBytes", null);
    }

    @Test
    void dataset_is_reused_for_the_same_scale_and_regenerated_for_another() {
        RecordingOperations o = new RecordingOperations();
        o.prepare(step("insert", "rel", 10));
        o.prepare(step("insert", "mongo", 10));
        o.prepare(step("insert", "rel", 20));

        assertThat(o.datasets.get(0)).isSameAs(o.datasets.get(1));
        assertThat(o.datasets.get(2)).isNotSameAs(o.datasets.get(0));
        assertThat(o.datasets.get(2).scale()).isEqualTo(20);
    }

    @Test
    void execute_without_prepare_is_rejected_and_nothing_runs() {
        RecordingOperations o = new RecordingOperations();
        assertThatThrownBy(() -> o.execute(step("insert", "rel", 10)))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("prepare");
        assertThat(o.calls).isEmpty();
    }

    @Test
    void every_execute_needs_its_own_prepare() {
        RecordingOperations o = new RecordingOperations();
        o.prepare(step("insert", "rel", 10));
        o.execute(step("insert", "rel", 10));
        assertThatThrownBy(() -> o.execute(step("insert", "rel", 10)))
                .isInstanceOf(IllegalStateException.class);
        assertThat(o.calls).filteredOn(c -> c.startsWith("execute:")).hasSize(1);
    }

    @Test
    void execute_for_a_different_step_than_prepared_is_rejected() {
        RecordingOperations o = new RecordingOperations();
        o.prepare(step("insert", "rel", 10));
        assertThatThrownBy(() -> o.execute(step("insert", "mongo", 10)))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> o.execute(step("delete-filter", "rel", 10)))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void disallowed_host_stops_before_anything_is_wiped() {
        doThrow(new IllegalStateException("host nicht erlaubt")).when(guard).assertTargetsAllowed(anyBoolean(), anyBoolean());
        RecordingOperations o = new RecordingOperations();

        assertThatThrownBy(() -> o.prepare(step("insert", "rel", 10)))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("host");
        assertThat(o.calls).isEmpty();
        verify(guard).assertTargetsAllowed(true, false);
    }

    @Test
    void verify_needs_affected_and_reports_failures() {
        RecordingOperations o = new RecordingOperations();
        o.failOnCheckDb = "mongo-ref";
        o.prepare(step("insert", "mongo-ref", 10));
        o.execute(step("insert", "mongo-ref", 10));

        assertThatThrownBy(() -> o.verify(step("insert", "mongo-ref", 10)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("affected");
        assertThatThrownBy(() -> o.verify(verifyStep("insert", "mongo-ref", 10, 10)))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("zu wenige");
    }

    @Test
    void verify_without_dataset_is_rejected() {
        RecordingOperations o = new RecordingOperations();
        assertThatThrownBy(() -> o.verify(verifyStep("insert", "rel", 10, 10)))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void finish_releases_the_dataset() {
        RecordingOperations o = new RecordingOperations();
        o.prepare(step("insert", "rel", 10));
        o.finish(List.of("rel"));
        assertThatThrownBy(() -> o.verify(verifyStep("insert", "rel", 10, 10)))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void assert_counts_reports_mismatch() {
        WriteOperations.assertCounts("rel", Map.of("customer", 10L), Map.of("customer", 10L));
        assertThatThrownBy(() ->
                        WriteOperations.assertCounts("rel", Map.of("customer", 10L), Map.of("customer", 9L)))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("customer erwartet 10");
    }

    @Test
    void assert_affected_reports_mismatch() {
        WriteOperations.assertAffected("rel", "update-all", 10, 10);
        assertThatThrownBy(() -> WriteOperations.assertAffected("mongo", "update-all", 10, 9))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("10 betroffene datensätze erwartet");
    }
}
