package at.spengergasse.sj2526pos1javaseed.benchmark.write;

import at.spengergasse.sj2526pos1javaseed.nosql.CloudMongo;
import at.spengergasse.sj2526pos1javaseed.nosql.ref.MongoReferencedRepository;
import at.spengergasse.sj2526pos1javaseed.testdata.RelationalTestDataWriter;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** config + schritt validierung, ablage der k6 läufe, datensatz (statistik + csv macht k6/write.js) */
class BenchmarkCoreTest {

    // ---------- config ----------

    @Test
    void config_defaults_match_issue_8() {
        BenchmarkConfig c = BenchmarkConfig.defaults();
        assertThat(c.databases()).containsExactly("rel", "mongo", "mongo-ref");
        assertThat(c.scales()).containsExactly(100, 1000, 100_000);
        assertThat(c.repetitions()).isEqualTo(5);
        assertThat(c.warmups()).isEqualTo(1);
        assertThat(c.seed()).isEqualTo(42L);
        assertThat(c.chunkSize()).isEqualTo(1000);
    }

    @Test
    void config_normalizes_and_validates() {
        BenchmarkConfig c = new BenchmarkConfig(null, List.of("REL", "mongo", "rel"), List.of(100, 100, 1000),
                null, null, null, null);
        assertThat(c.databases()).containsExactly("rel", "mongo");
        assertThat(c.scales()).containsExactly(100, 1000);
        assertThat(c.includesRelational()).isTrue();
        assertThat(c.includesMongo()).isTrue();
        assertThat(new BenchmarkConfig(null, List.of("mongo-ref"), List.of(10), 1, 0, 1L, 1)
                .includesRelational()).isFalse();
    }

    @Test
    void config_rejects_invalid_values() {
        assertThatThrownBy(() -> new BenchmarkConfig(null, List.of("oracle"), null, null, null, null, null))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("oracle");
        assertThatThrownBy(() -> new BenchmarkConfig(null, List.of(" "), null, null, null, null, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new BenchmarkConfig(null, null, List.of(5), null, null, null, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new BenchmarkConfig(null, null, List.of(200_000), null, null, null, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new BenchmarkConfig(null, null, null, 0, null, null, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new BenchmarkConfig(null, null, null, null, -1, null, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new BenchmarkConfig(null, null, null, null, null, null, 0))
                .isInstanceOf(IllegalArgumentException.class);
    }

    // ---------- einzelner schritt (prepare / execute / verify) ----------

    @Test
    void step_normalizes_and_defaults() {
        WriteStep step = new WriteStep(" UPDATE-ALL ", "Mongo-Ref", 100, null, null, null);
        assertThat(step.operation()).isEqualTo("update-all");
        assertThat(step.database()).isEqualTo("mongo-ref");
        assertThat(step.seed()).isEqualTo(42L);
        assertThat(step.chunkSize()).isEqualTo(1000);
        assertThat(step.relational()).isFalse();
        assertThat(new WriteStep("insert", "rel", 10).relational()).isTrue();
        assertThat(new WriteStep("INSERT-ONE", "mongo", 10).operation()).isEqualTo("insert-one");
    }

    @Test
    void step_rejects_invalid_values() {
        assertThatThrownBy(() -> new WriteStep("truncate", "rel", 100))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("truncate");
        assertThatThrownBy(() -> new WriteStep("insert", "oracle", 100))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("oracle");
        assertThatThrownBy(() -> new WriteStep("insert", "rel", 5))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new WriteStep("insert", "rel", null, null, null, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new WriteStep("insert", "rel", 100, 1L, 0, null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    // ---------- läufe von k6 (WriteRunStore) ----------

    @Test
    void run_store_keeps_k6_results_and_protects_fixed_fields() {
        WriteRunStore store = new WriteRunStore();
        Map<String, Object> created = store.create(
                new BenchmarkConfig(List.of("insert", "update-all"), List.of("rel", "mongo"), List.of(10, 20), 3, 1, 1L, 10));
        long id = (Long) created.get("id");
        assertThat(created).containsEntry("status", "RUNNING").containsEntry("totalSteps", 2 * 2 * 2 * 4)
                .containsEntry("completedSteps", 0);

        Map<String, Object> update = new java.util.HashMap<>();
        update.put("status", "FINISHED");
        update.put("completedSteps", 32);
        update.put("id", 999);
        update.put("totalSteps", 1);
        update.put("measurementsCsv", "id,database\n");
        update.put("summaryCsv", "operation\n");
        Map<String, Object> after = store.update(id, update).orElseThrow();

        assertThat(after).containsEntry("id", id).containsEntry("totalSteps", 32)
                .containsEntry("status", "FINISHED").containsEntry("completedSteps", 32)
                .doesNotContainKeys("measurementsCsv", "summaryCsv");
        assertThat(store.measurementsCsv(id)).contains("id,database\n");
        assertThat(store.summaryCsv(id)).contains("operation\n");
        assertThat(store.update(id + 1, update)).isEmpty();
    }

    @Test
    void run_store_aborts_running_runs_on_request_and_after_silence() {
        java.util.concurrent.atomic.AtomicReference<java.time.Instant> now =
                new java.util.concurrent.atomic.AtomicReference<>(java.time.Instant.parse("2026-12-01T10:00:00Z"));
        java.time.Clock clock = new java.time.Clock() {
            @Override public java.time.ZoneId getZone() { return java.time.ZoneOffset.UTC; }
            @Override public java.time.Clock withZone(java.time.ZoneId zone) { return this; }
            @Override public java.time.Instant instant() { return now.get(); }
        };
        WriteRunStore store = new WriteRunStore(clock);
        long finished = (Long) store.create(BenchmarkConfig.defaults()).get("id");
        store.update(finished, Map.of("status", "FINISHED"));
        long running = (Long) store.create(BenchmarkConfig.defaults()).get("id");

        // k6 meldet abbruch -> nur der laufende lauf wird ABORTED
        assertThat(store.abortRunning("abgebrochen")).isEqualTo(1);
        assertThat(store.get(running).orElseThrow()).containsEntry("status", "ABORTED")
                .containsEntry("error", "abgebrochen").containsKey("finishedAt");
        assertThat(store.get(finished).orElseThrow()).containsEntry("status", "FINISHED");

        // ohne meldung: erst nach STALE_AFTER als ABORTED anzeigen, jede meldung setzt die frist zurück
        long silent = (Long) store.create(BenchmarkConfig.defaults()).get("id");
        now.set(now.get().plus(WriteRunStore.STALE_AFTER).minusSeconds(1));
        store.update(silent, Map.of("completedSteps", 1));
        now.set(now.get().plus(WriteRunStore.STALE_AFTER).minusSeconds(1));
        assertThat(store.get(silent).orElseThrow()).containsEntry("status", "RUNNING");
        now.set(now.get().plusSeconds(2));
        assertThat(store.all().getFirst()).containsEntry("status", "ABORTED")
                .hasEntrySatisfying("error", e -> assertThat((String) e).contains("keine Meldung"));
    }

    @Test
    void run_store_lists_newest_first_and_csv_missing_until_uploaded() {
        WriteRunStore store = new WriteRunStore();
        store.create(BenchmarkConfig.defaults());
        store.create(BenchmarkConfig.defaults());
        assertThat(store.all()).extracting(r -> r.get("id")).containsExactly(2L, 1L);
        assertThat(store.measurementsCsv(1)).isEmpty();
        assertThat(store.get(3)).isEmpty();
    }

    // ---------- datensatz ----------

    @Test
    void dataset_is_deterministic_and_counts_are_consistent() {
        BenchmarkDataset a = BenchmarkDataset.generate(42, 100, 30);
        BenchmarkDataset b = BenchmarkDataset.generate(42, 100, 1000);

        assertThat(a.customers()).isEqualTo(b.customers());
        assertThat(a.documents()).hasSize(100);
        assertThat(a.stores()).hasSize(a.catalog().stores().size())
                .extracting(s -> s.storeId()).isSorted();
        assertThat(a.expectedRelationalRows()).containsEntry("customer", 100L)
                .containsEntry("orders", a.placementCount())
                .containsEntry("order_placement", a.placementCount())
                .containsEntry("billing_information", a.billingCount())
                .containsKeys(RelationalTestDataWriter.TABLES.toArray(String[]::new));
        assertThat(a.expectedReferencedCounts())
                .containsKeys(MongoReferencedRepository.ALL_COLLECTIONS.toArray(String[]::new))
                .containsEntry(MongoReferencedRepository.ORDERS, a.placementCount());
    }

    @Test
    void chunks_cover_all_items_in_order() {
        List<List<Integer>> chunks = BenchmarkDataset.chunks(List.of(1, 2, 3, 4, 5, 6, 7), 3);
        assertThat(chunks).containsExactly(List.of(1, 2, 3), List.of(4, 5, 6), List.of(7));
    }

    // ---------- operationen ----------

    @Test
    void operations_default_to_insert_and_are_validated() {
        assertThat(BenchmarkConfig.defaults().operations()).containsExactly("insert");
        // reihenfolge wie erlaubt, doppelte raus, gross/klein egal
        BenchmarkConfig c = new BenchmarkConfig(List.of("DELETE-FILTER", "insert", "update-all", "insert"),
                null, List.of(10), 1, 0, 1L, 10);
        assertThat(c.operations()).containsExactly("insert", "update-all", "delete-filter");
        assertThatThrownBy(() -> new BenchmarkConfig(List.of("truncate"), null, null, null, null, null, null))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("truncate");
        // schritte = skalierungen x operationen x dbs x (warmups + wiederholungen)
        assertThat(new BenchmarkConfig(List.of("insert", "update-all"),
                List.of("rel", "mongo"), List.of(10, 20), 3, 1, 1L, 10).totalSteps()).isEqualTo(2 * 2 * 2 * 4);
    }

    @Test
    void filter_city_is_most_frequent_and_delete_expectations_add_up() {
        BenchmarkDataset ds = BenchmarkDataset.generate(42, 1000, 1000);
        String city = ds.filterCity();
        long inCity = ds.customers().stream().filter(c -> city.equals(c.city())).count();
        assertThat(ds.filterCustomers()).hasSize((int) inCity);
        // keine andere stadt kommt öfter vor
        ds.customers().stream().map(c -> c.city()).distinct().forEach(other ->
                assertThat(ds.customers().stream().filter(c -> other.equals(c.city())).count()).isLessThanOrEqualTo(inCity));

        long billings = ds.filterCustomers().stream().mapToLong(c -> c.billings().size()).sum();
        long placements = ds.filterCustomers().stream().mapToLong(c -> c.placements().size()).sum();
        assertThat(ds.expectedRelationalRowsAfterDelete())
                .containsEntry("customer", 1000 - inCity)
                .containsEntry("billing_information", ds.billingCount() - billings)
                .containsEntry("orders", ds.placementCount() - placements)
                .containsEntry("order_placement", ds.placementCount() - placements)
                .containsEntry("film", ds.expectedRelationalRows().get("film"));
        assertThat(ds.expectedReferencedCountsAfterDelete())
                .containsEntry(MongoReferencedRepository.CUSTOMERS, 1000 - inCity)
                .containsEntry(MongoReferencedRepository.ADDRESSES, 1000 - inCity)
                .containsEntry(MongoReferencedRepository.ORDERS, ds.placementCount() - placements)
                .containsEntry(MongoReferencedRepository.STORES, ds.expectedReferencedCounts().get(MongoReferencedRepository.STORES));
    }

    @Test
    void mongo_schema_is_an_optional_target() {
        assertThat(BenchmarkConfig.defaults().databases()).containsExactly("rel", "mongo", "mongo-ref");
        BenchmarkConfig c = new BenchmarkConfig(null, List.of("mongo-schema", "mongo"), null, null, null, null, null);
        assertThat(c.databases()).containsExactly("mongo", "mongo-schema");
        assertThat(c.includesMongo()).isTrue();
        assertThat(c.includesRelational()).isFalse();
    }

    @Test
    void config_accepts_cloud_targets() {
        BenchmarkConfig c = new BenchmarkConfig(null, List.of("mongo-ref-cloud", "mongo", "mongo-cloud"), null,
                null, null, null, null);
        assertThat(c.databases()).containsExactly("mongo", "mongo-cloud", "mongo-ref-cloud");
        assertThat(c.includesCloud()).isTrue();
        assertThat(BenchmarkConfig.defaults().includesCloud()).isFalse();
        assertThat(new WriteStep("insert", "MONGO-CLOUD", 100).database()).isEqualTo("mongo-cloud");
    }

    @Test
    void cloud_names_and_missing_configuration() {
        assertThat(CloudMongo.base("mongo-ref-cloud")).isEqualTo("mongo-ref");
        assertThat(CloudMongo.base("mongo-cloud")).isEqualTo("mongo");
        assertThat(CloudMongo.base("mongo")).isEqualTo("mongo");
        assertThat(CloudMongo.isCloud("mongo-ref")).isFalse();

        CloudMongo none = new CloudMongo("  ", "videothek", null);
        assertThat(none.available()).isFalse();
        assertThatThrownBy(none::requireAvailable).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("MONGODB_URI");
    }
}
