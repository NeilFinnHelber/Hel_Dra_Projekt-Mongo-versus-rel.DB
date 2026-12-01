package at.spengergasse.sj2526pos1javaseed.benchmark.write;

import at.spengergasse.sj2526pos1javaseed.nosql.MongoCustomerRepository;
import at.spengergasse.sj2526pos1javaseed.nosql.model.CustomerDocument;
import at.spengergasse.sj2526pos1javaseed.nosql.ref.MongoReferencedRepository;
import at.spengergasse.sj2526pos1javaseed.testdata.MongoReferencedTestDataWriter;
import at.spengergasse.sj2526pos1javaseed.testdata.MongoTestDataWriter;
import at.spengergasse.sj2526pos1javaseed.testdata.RelationalTestDataWriter;
import at.spengergasse.sj2526pos1javaseed.testdata.TestData;
import at.spengergasse.sj2526pos1javaseed.testdata.TestDataService;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.Projections;
import com.mongodb.client.model.Updates;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.bson.Document;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;

/**
 * write benchmark: insert, update (mit/ohne filter) und delete (mit filter)
 * für rel, mongo und mongo-ref, mehrere skalierungen und wiederholungen
 *
 * <pre>
 * host allowlist prüfen (vor jedem löschen)
 * pro skalierung:
 *   datensatz einmal generieren (fixer seed, nicht gemessen)
 *   pro operation:
 *     pro wiederholung (erst warmups, dann gemessene):
 *       pro datenbank (reihenfolge rotiert pro wiederholung):
 *         prepare   nicht gemessen  db leeren (+ bei update/delete: datensatz neu einfügen)
 *         execute   gemessen        die operation (System.nanoTime)
 *         verify    nicht gemessen  betroffene datensätze / db zustand prüfen
 * statistik über die gemessenen wiederholungen
 * </pre>
 *
 * operationen (filter = häufigste stadt im datensatz, BenchmarkDataset.filterCity):
 *   insert         kompletten datensatz einfügen (insertMany / jdbc batch)
 *   insert-one     wie insert, aber datensatz für datensatz (insertOne / einzeiliger jdbc insert)
 *   update-filter  nachname aller kunden der stadt ändern
 *   update-all     nachname aller kunden ändern
 *   delete-filter  kunden der stadt löschen, inkl. billings, bestellungen und placements
 *
 * pro db:
 *   rel       jdbc (wie RelationalTestDataWriter), delete als ein statement mit data-modifying ctes
 *   mongo     ein dokument pro kunde -> updateMany / deleteMany (MongoCustomerRepository)
 *   mongo-schema wie mongo, collection aber mit json-schema validator (CustomerSchema)
 *   mongo-ref adressen per stadt suchen, dann ref_* collections (MongoReferencedRepository)
 *
 * - start() läuft async auf einem single thread executor (wie BenchmarkRunner),
 *   ergebnisse nur im speicher, abruf per id
 * - fehler -> report status FAILED, bisherige messungen bleiben erhalten
 */
@Slf4j
@Service
public class WriteBenchmark {

    /** neuer nachname bei den updates (unterscheidet sich von allen generierten namen) */
    static final String NEW_LAST_NAME = "Geaendert";

    private final TestDataService testDataService;
    private final JdbcTemplate jdbcTemplate;
    private final MongoClient mongoClient;
    private final MongoDatabase mongoDatabase;
    private final MongoCustomerRepository mongoRepository;
    private final MongoReferencedRepository refRepository;
    private final RelationalTestDataWriter relWriter;
    private final MongoTestDataWriter mongoWriter;
    private final MongoReferencedTestDataWriter refWriter;

    // läufe müssen hintereinander laufen, sonst stören sie sich gegenseitig
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Map<Long, BenchmarkReport> reports = new ConcurrentHashMap<>();
    private final AtomicLong ids = new AtomicLong();

    @Value("${spring.datasource.url:}")
    private String datasourceUrl = "";

    /** json-schema im normalbetrieb aktiv -> nach dem lauf wieder auf customers setzen */
    @Value("${app.mongodb.schema-validation:true}")
    private boolean schemaValidation = true;

    public WriteBenchmark(TestDataService testDataService,
                          JdbcTemplate jdbcTemplate,
                          PlatformTransactionManager transactionManager,
                          MongoClient mongoClient,
                          MongoDatabase mongoDatabase,
                          MongoCustomerRepository mongoCustomerRepository,
                          MongoReferencedRepository mongoReferencedRepository) {
        this.testDataService = testDataService;
        this.jdbcTemplate = jdbcTemplate;
        this.mongoClient = mongoClient;
        this.mongoDatabase = mongoDatabase;
        this.mongoRepository = mongoCustomerRepository;
        this.refRepository = mongoReferencedRepository;
        this.relWriter = new RelationalTestDataWriter(jdbcTemplate, new TransactionTemplate(transactionManager));
        this.mongoWriter = new MongoTestDataWriter(mongoDatabase, mongoCustomerRepository);
        this.refWriter = new MongoReferencedTestDataWriter(mongoDatabase, mongoReferencedRepository);
    }

    /** startet einen lauf async, gibt den report sofort zurück (status RUNNING) */
    public BenchmarkReport start(BenchmarkConfig config) {
        BenchmarkReport report = new BenchmarkReport(ids.incrementAndGet(), config);
        reports.put(report.getId(), report);
        executor.submit(() -> run(report));
        return report;
    }

    public Optional<BenchmarkReport> get(long id) {
        return Optional.ofNullable(reports.get(id));
    }

    /** alle läufe seit dem start des backends, neueste zuerst (nur im speicher) */
    public List<BenchmarkReport> all() {
        return reports.values().stream()
                .sorted(java.util.Comparator.comparingLong(BenchmarkReport::getId).reversed())
                .toList();
    }

    @PreDestroy
    void shutdown() {
        executor.shutdownNow();
    }

    /** führt den lauf synchron aus (vom executor bzw. direkt aus den tests) */
    void run(BenchmarkReport report) {
        BenchmarkConfig config = report.getConfig();
        try {
            testDataService.assertTargetsAllowed(config.includesRelational(), config.includesMongo());
            if (config.includesRelational()) {
                dropLeftoverIndexes();
            }
            report.setEnvironment(describeEnvironment(config));
            log.info("Write benchmark {} startet: operations={}, databases={}, scales={}, warmups={}, repetitions={}, seed={}, chunkSize={}",
                    report.getId(), config.operations(), config.databases(), config.scales(), config.warmups(),
                    config.repetitions(), config.seed(), config.chunkSize());

            long id = 0;
            for (int scale : config.scales()) {
                long g = System.nanoTime();
                BenchmarkDataset dataset = BenchmarkDataset.generate(config.seed(), scale, config.chunkSize());
                log.info("Datensatz scale={} generiert in {} ms (nicht gemessen)", scale,
                        (System.nanoTime() - g) / 1_000_000);

                for (String operation : config.operations()) {
                    int total = config.warmups() + config.repetitions();
                    for (int run = 0; run < total; run++) {
                        boolean warmup = run < config.warmups();
                        int repetition = warmup ? run + 1 : run - config.warmups() + 1;
                        for (String database : rotate(config.databases(), run)) {
                            prepare(operation, database, dataset);

                            Instant startedAt = Instant.now();
                            long t0 = System.nanoTime();
                            long affected = execute(operation, database, dataset);
                            long nanos = System.nanoTime() - t0;

                            long records = verify(operation, database, dataset, affected);
                            // speicher des datensatzes, nur nach einem insert relevant (nicht gemessen).
                            // fehler hier dürfen den lauf nicht abbrechen -> nullptr
                            Long storage = null;
                            if (operation.startsWith("insert")) {
                                try {
                                    storage = storageBytes(database);
                                } catch (Exception e) {
                                    log.warn("speicher für {} konnte nicht ermittelt werden: {}", database, e.getMessage());
                                }
                            }

                            BenchmarkMeasurement m = BenchmarkMeasurement.of(++id, operation, database, scale,
                                    repetition, warmup, nanos, records, startedAt, storage);
                            report.add(m);
                            log.info("[{}/{}] {} {} scale={} {} {}: {} ms ({} datensätze)", report.getCompletedSteps(),
                                    report.getTotalSteps(), operation, database, scale, warmup ? "warmup" : "rep",
                                    repetition, String.format("%.3f", m.durationMs()), records);
                        }
                    }
                }
            }
            report.finish();
        } catch (Exception e) {
            log.error("Write benchmark {} fehlgeschlagen: {}", report.getId(), e.getMessage(), e);
            report.fail(e.getMessage());
        } finally {
            restoreSchema(config);
        }
    }

    /**
     * das ziel "mongo" legt customers ohne validator an. danach den normalzustand wiederherstellen
     * (schema aktiv, per collMod, daten bleiben), damit die app weiter validiert
     */
    private void restoreSchema(BenchmarkConfig config) {
        if (!schemaValidation || !(config.databases().contains("mongo") || config.databases().contains("mongo-schema"))) {
            return;
        }
        try {
            at.spengergasse.sj2526pos1javaseed.nosql.CustomerSchema.apply(mongoDatabase, MongoCustomerRepository.COLLECTION_NAME);
        } catch (Exception e) {
            log.warn("JSON-Schema konnte nach dem lauf nicht wieder aktiviert werden: {}", e.getMessage());
        }
    }

    /**
     * TRUNCATE behält indexe. der query-benchmark (BenchmarkRunner, variante "mit index") legt
     * zusätzliche indexe auf customer an -> vor dem lauf entfernen, damit rel nur mit den
     * schema-indexen (pk, unique, aus flyway) gemessen wird, wie mongo (collections werden neu angelegt)
     */
    private void dropLeftoverIndexes() {
        jdbcTemplate.execute("DROP INDEX IF EXISTS bench_customer_city_idx");
        jdbcTemplate.execute("DROP INDEX IF EXISTS bench_customer_nick_idx");
    }

    // ---------- pro operation und datenbank: vorbereiten / ausführen / prüfen ----------

    /**
     * nicht gemessen: db leeren (TRUNCATE bzw. collections droppen + leer neu anlegen),
     * bei update/delete danach den kompletten datensatz einfügen ("vor jedem test neu seeden")
     */
    void prepare(String operation, String database, BenchmarkDataset dataset) {
        switch (database) {
            case "rel" -> relWriter.wipe();
            case "mongo" -> mongoWriter.wipe(false);
            case "mongo-schema" -> mongoWriter.wipe(true);
            case "mongo-ref" -> refWriter.wipe();
            default -> throw new IllegalArgumentException("unbekannte datenbank " + database);
        }
        // insert-varianten brauchen keinen vorab datensatz (prepare füllt nur für update/delete)
        if (!operation.startsWith("insert")) {
            insertAll(database, dataset);
        }
    }

    /** gemessen: nur die persistenz arbeit, @return anzahl betroffener datensätze laut datenbank */
    long execute(String operation, String database, BenchmarkDataset dataset) {
        return switch (operation) {
            case "insert" -> {
                insertAll(database, dataset);
                yield dataset.scale();
            }
            case "insert-one" -> {
                insertOneByOne(database, dataset);
                yield dataset.scale();
            }
            case "update-filter" -> updateByCity(database, dataset.filterCity());
            case "update-all" -> updateAll(database);
            case "delete-filter" -> deleteByCity(database, dataset.filterCity());
            default -> throw new IllegalArgumentException("unbekannte operation " + operation);
        };
    }

    /**
     * nicht gemessen: prüft den db zustand gegen den datensatz, sonst IllegalStateException
     * @return anzahl betroffener kunden (spalte records im export)
     */
    long verify(String operation, String database, BenchmarkDataset dataset, long affected) {
        long filtered = dataset.filterCustomers().size();
        switch (operation) {
            case "insert", "insert-one" -> {
                assertCounts(database, expectedAfterInsert(database, dataset), actualCounts(database));
                return dataset.scale();
            }
            case "update-filter" -> {
                assertAffected(database, operation, filtered, affected);
                assertCounts(database, Map.of("nachname geändert", filtered),
                        Map.of("nachname geändert", countUpdated(database)));
                return filtered;
            }
            case "update-all" -> {
                assertAffected(database, operation, dataset.scale(), affected);
                assertCounts(database, Map.of("nachname geändert", (long) dataset.scale()),
                        Map.of("nachname geändert", countUpdated(database)));
                return dataset.scale();
            }
            case "delete-filter" -> {
                // mongo-ref liefert die summe aller gelöschten dokumente (kunden + kinder), daher nur zustand prüfen
                if (!"mongo-ref".equals(database)) {
                    assertAffected(database, operation, filtered, affected);
                }
                assertCounts(database, expectedAfterDelete(database, dataset), actualCounts(database));
                return filtered;
            }
            default -> throw new IllegalArgumentException("unbekannte operation " + operation);
        }
    }

    // ---------- insert ----------

    private void insertAll(String database, BenchmarkDataset dataset) {
        int chunk = dataset.chunkSize();
        switch (database) {
            case "rel" -> {
                relWriter.writeCatalog(dataset.catalog());
                for (List<TestData.Customer> customers : BenchmarkDataset.chunks(dataset.customers(), chunk)) {
                    relWriter.writeCustomers(customers);
                }
            }
            case "mongo", "mongo-schema" -> {
                for (List<CustomerDocument> docs : BenchmarkDataset.chunks(dataset.documents(), chunk)) {
                    mongoWriter.writeDocuments(docs);
                }
            }
            case "mongo-ref" -> {
                refWriter.writeCatalog(dataset.stores());
                for (List<CustomerDocument> docs : BenchmarkDataset.chunks(dataset.documents(), chunk)) {
                    refWriter.writeDocuments(docs);
                }
            }
            default -> throw new IllegalArgumentException("unbekannte datenbank " + database);
        }
    }

    /**
     * insert-one: jeder datensatz einzeln (insertOne / einzeiliger jdbc insert in
     * eigener transaktion). der katalog wird wie bei insert vorab einmal geschrieben,
     * er ist shared data und bei beiden varianten identisch
     */
    private void insertOneByOne(String database, BenchmarkDataset dataset) {
        switch (database) {
            case "rel" -> {
                relWriter.writeCatalog(dataset.catalog());
                for (TestData.Customer customer : dataset.customers()) {
                    relWriter.writeCustomers(List.of(customer));
                }
            }
            case "mongo", "mongo-schema" -> {
                for (CustomerDocument doc : dataset.documents()) {
                    mongoRepository.insert(doc);
                }
            }
            case "mongo-ref" -> {
                refWriter.writeCatalog(dataset.stores());
                for (CustomerDocument doc : dataset.documents()) {
                    refWriter.writeDocuments(List.of(doc));
                }
            }
            default -> throw new IllegalArgumentException("unbekannte datenbank " + database);
        }
    }

    // ---------- update / delete ----------

    private long updateByCity(String database, String city) {
        return switch (database) {
            case "rel" -> jdbcTemplate.update("update customer set last_name = ? where address_city = ?",
                    NEW_LAST_NAME, city);
            case "mongo", "mongo-schema" -> mongoDatabase.getCollection(MongoCustomerRepository.COLLECTION_NAME)
                    .updateMany(Filters.eq("address.city", city), Updates.set("lastName", NEW_LAST_NAME))
                    .getModifiedCount();
            // referenziert: stadt steht in ref_addresses -> erst adress ids holen (wie ein join), dann kunden ändern
            case "mongo-ref" -> mongoDatabase.getCollection(MongoReferencedRepository.CUSTOMERS)
                    .updateMany(Filters.in("addressId", addressIdsInCity(city)), Updates.set("lastName", NEW_LAST_NAME))
                    .getModifiedCount();
            default -> throw new IllegalArgumentException("unbekannte datenbank " + database);
        };
    }

    private long updateAll(String database) {
        return switch (database) {
            case "rel" -> jdbcTemplate.update("update customer set last_name = ?", NEW_LAST_NAME);
            case "mongo", "mongo-schema" -> mongoRepository.updateLastNameAll(NEW_LAST_NAME);
            case "mongo-ref" -> refRepository.updateLastNameAll(NEW_LAST_NAME);
            default -> throw new IllegalArgumentException("unbekannte datenbank " + database);
        };
    }

    private long deleteByCity(String database, String city) {
        return switch (database) {
            // ein statement: placements -> bestellungen, billings, kunden (fk prüfung am statement ende)
            case "rel" -> jdbcTemplate.update("""
                    with c as (select id from customer where address_city = ?),
                         p as (delete from order_placement where customer_id in (select id from c) returning order_id),
                         o as (delete from orders where id in (select order_id from p)),
                         b as (delete from billing_information where customer_id in (select id from c))
                    delete from customer where id in (select id from c)
                    """, city);
            // ein dokument pro kunde, alles eingebettet
            case "mongo", "mongo-schema" -> mongoRepository.deleteByCity(city);
            // kunden + adressen + billings + placements + bestellungen (summe aller gelöschten dokumente)
            case "mongo-ref" -> refRepository.deleteByCity(city);
            default -> throw new IllegalArgumentException("unbekannte datenbank " + database);
        };
    }

    private List<Long> addressIdsInCity(String city) {
        List<Long> ids = new ArrayList<>();
        mongoDatabase.getCollection(MongoReferencedRepository.ADDRESSES)
                .find(Filters.eq("city", city))
                .projection(Projections.include("_id"))
                .forEach(d -> ids.add(((Number) d.get("_id")).longValue()));
        return ids;
    }

    // ---------- speicher ----------

    /**
     * speicherbedarf des gerade eingefügten datensatzes in bytes
     *
     * - rel: pg_total_relation_size (tabelle + indexes + toast) über alle
     *   generator tabellen
     * - mongo/mongo-schema: collStats -> size + totalIndexSize
     *   (size = unkomprimierte logical size; storageSize würde den
     *   wiredtiger cachestand abbilden und unmittelbar nach dem insert
     *   viel zu klein ausfallen, bis der nächste checkpoint läuft)
     * - mongo-ref: summe über alle ref_* collections
     */
    private Long storageBytes(String database) {
        return switch (database) {
            case "rel" -> jdbcTemplate.queryForObject("""
                    select coalesce(sum(pg_total_relation_size(c.oid)), 0)
                    from pg_class c
                    join pg_namespace n on n.oid = c.relnamespace
                    where n.nspname = 'public' and c.relname in (%s)
                    """.formatted(String.join(", ",
                            RelationalTestDataWriter.TABLES.stream().map(t -> "'" + t + "'").toList())),
                    Long.class);
            case "mongo", "mongo-schema" -> collectionStorage(MongoCustomerRepository.COLLECTION_NAME);
            case "mongo-ref" -> MongoReferencedRepository.ALL_COLLECTIONS.stream()
                    .mapToLong(this::collectionStorage).sum();
            default -> null;
        };
    }

    private long collectionStorage(String name) {
        Document stats = mongoDatabase.runCommand(new Document("collStats", name));
        return number(stats, "size") + number(stats, "totalIndexSize");
    }

    private static long number(Document doc, String key) {
        Object v = doc.get(key);
        return v instanceof Number n ? n.longValue() : 0;
    }

    // ---------- prüfen ----------

    private Map<String, Long> expectedAfterInsert(String database, BenchmarkDataset dataset) {
        return switch (database) {
            case "rel" -> dataset.expectedRelationalRows();
            case "mongo", "mongo-schema" -> Map.of(MongoCustomerRepository.COLLECTION_NAME, (long) dataset.scale());
            case "mongo-ref" -> dataset.expectedReferencedCounts();
            default -> throw new IllegalArgumentException("unbekannte datenbank " + database);
        };
    }

    private Map<String, Long> expectedAfterDelete(String database, BenchmarkDataset dataset) {
        return switch (database) {
            case "rel" -> dataset.expectedRelationalRowsAfterDelete();
            case "mongo", "mongo-schema" -> Map.of(MongoCustomerRepository.COLLECTION_NAME,
                    (long) dataset.scale() - dataset.filterCustomers().size());
            case "mongo-ref" -> dataset.expectedReferencedCountsAfterDelete();
            default -> throw new IllegalArgumentException("unbekannte datenbank " + database);
        };
    }

    private Map<String, Long> actualCounts(String database) {
        return switch (database) {
            case "rel" -> relWriter.rowCounts();
            case "mongo", "mongo-schema" -> Map.of(MongoCustomerRepository.COLLECTION_NAME, mongoWriter.count());
            case "mongo-ref" -> refWriter.counts();
            default -> throw new IllegalArgumentException("unbekannte datenbank " + database);
        };
    }

    /** kunden mit dem neuen nachnamen */
    private long countUpdated(String database) {
        return switch (database) {
            case "rel" -> jdbcTemplate.queryForObject("select count(*) from customer where last_name = ?",
                    Long.class, NEW_LAST_NAME);
            case "mongo", "mongo-schema" -> mongoDatabase.getCollection(MongoCustomerRepository.COLLECTION_NAME)
                    .countDocuments(Filters.eq("lastName", NEW_LAST_NAME));
            case "mongo-ref" -> mongoDatabase.getCollection(MongoReferencedRepository.CUSTOMERS)
                    .countDocuments(Filters.eq("lastName", NEW_LAST_NAME));
            default -> throw new IllegalArgumentException("unbekannte datenbank " + database);
        };
    }

    static void assertAffected(String database, String operation, long expected, long actual) {
        if (expected != actual) {
            throw new IllegalStateException(database + " " + operation + ": " + expected
                    + " betroffene datensätze erwartet, datenbank meldet " + actual);
        }
    }

    static void assertCounts(String database, Map<String, Long> expected, Map<String, Long> actual) {
        for (Map.Entry<String, Long> e : expected.entrySet()) {
            Long got = actual.get(e.getKey());
            if (!e.getValue().equals(got)) {
                throw new IllegalStateException(database + ": " + e.getKey() + " erwartet " + e.getValue()
                        + " datensätze, gefunden " + got + " (alle: " + actual + ")");
            }
        }
    }

    /** reihenfolge pro wiederholung verschieben, damit keine db immer als erste/letzte läuft */
    static List<String> rotate(List<String> databases, int run) {
        List<String> out = new ArrayList<>(databases.size());
        for (int i = 0; i < databases.size(); i++) {
            out.add(databases.get((i + run) % databases.size()));
        }
        return out;
    }

    // ---------- rahmenbedingungen für den export ----------

    /**
     * db versionen + durability (postgres synchronous_commit, mongo write concern) + schreibpfad
     * fehler beim abfragen brechen den lauf nicht ab, der wert wird dann "n/a (...)"
     */
    Map<String, String> describeEnvironment(BenchmarkConfig config) {
        Map<String, String> env = new LinkedHashMap<>();
        env.put("javaVersion", System.getProperty("java.version"));
        if (config.includesRelational()) {
            env.put("postgresVersion", safe(() -> jdbcTemplate.queryForObject("show server_version", String.class)));
            env.put("postgresSynchronousCommit",
                    safe(() -> jdbcTemplate.queryForObject("show synchronous_commit", String.class)));
            env.put("postgresWritePath", "JDBC batch / statements (RelationalTestDataWriter), 1 transaction per chunk, "
                    + "reWriteBatchedInserts=" + datasourceUrl.contains("reWriteBatchedInserts=true"));
        }
        if (config.includesMongo()) {
            env.put("mongoVersion", safe(() -> admin("buildInfo").getString("version")));
            env.put("mongoTopology", safe(() -> {
                Document hello = admin("hello");
                return hello.containsKey("setName") ? "replicaSet " + hello.getString("setName") : "standalone";
            }));
            // client seitig nicht gesetzt = ACKNOWLEDGED mit w/j = null -> server default gilt
            env.put("mongoWriteConcernClient", safe(() -> mongoDatabase.getWriteConcern().toString()));
            env.put("mongoWriteConcernServerDefault", safe(() -> {
                Document res = admin("getDefaultRWConcern");
                Object wc = res.get("defaultWriteConcern");
                return (wc instanceof Document d ? d.toJson() : String.valueOf(wc))
                        + " (source=" + res.get("defaultWriteConcernSource") + ")";
            }));
            env.put("mongoWritePath", "insertMany per chunk and collection, updateMany/deleteMany (mongodb-driver-sync)");
            if (config.databases().contains("mongo-schema")) {
                env.put("mongoSchemaValidation", "mongo: customers ohne validator, mongo-schema: customers mit "
                        + "$jsonSchema validator (validationLevel strict, validationAction error)");
            }
        }
        return env;
    }

    private Document admin(String command) {
        return mongoClient.getDatabase("admin").runCommand(new Document(command, 1));
    }

    private static String safe(ThrowingSupplier supplier) {
        try {
            String value = supplier.get();
            return value != null ? value : "n/a";
        } catch (Exception e) {
            return "n/a (" + e.getMessage() + ")";
        }
    }

    @FunctionalInterface
    private interface ThrowingSupplier {
        String get() throws Exception;
    }
}
