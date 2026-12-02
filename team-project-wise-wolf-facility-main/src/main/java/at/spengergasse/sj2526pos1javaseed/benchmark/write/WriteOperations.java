package at.spengergasse.sj2526pos1javaseed.benchmark.write;

import at.spengergasse.sj2526pos1javaseed.nosql.CloudMongo;
import at.spengergasse.sj2526pos1javaseed.nosql.CustomerSchema;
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
import lombok.extern.slf4j.Slf4j;
import org.bson.Document;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * datenbank seite des write benchmarks: insert, update (mit/ohne filter), delete (mit filter)
 * für rel, mongo, mongo-schema und mongo-ref
 *
 * GEMESSEN WIRD NICHT HIER, sondern in k6 (k6/write.js). k6 ruft pro messung drei endpoints auf:
 *
 * <pre>
 * POST /tests/write/prepare   prepare()  nicht gemessen: db leeren, bei update/delete datensatz neu einfügen
 * POST /tests/write/execute   execute()  von k6 GEMESSEN: nur die operation
 * POST /tests/write/verify    verify()   nicht gemessen: betroffene datensätze / db zustand prüfen
 * </pre>
 *
 * schleifen (skalierungen, operationen, wiederholungen, warmups, db reihenfolge), statistik
 * und export macht k6. der datensatz kommt aus dem testdaten generator (fixer seed) und wird
 * zwischen den aufrufen im speicher gehalten, damit execute nichts generieren muss.
 *
 * operationen (filter = häufigste stadt im datensatz, BenchmarkDataset.filterCity):
 *   insert         kompletten datensatz einfügen (insertMany / jdbc batch)
 *   insert-one     wie insert, aber datensatz für datensatz (insertOne / einzeiliger jdbc insert)
 *   update-filter  nachname aller kunden der stadt ändern
 *   update-all     nachname aller kunden ändern
 *   delete-filter  kunden der stadt löschen, inkl. billings, bestellungen und placements
 *
 * pro db:
 *   rel          jdbc (wie RelationalTestDataWriter), delete als ein statement mit data-modifying ctes
 *   mongo        ein dokument pro kunde -> updateMany / deleteMany (MongoCustomerRepository)
 *   mongo-schema wie mongo, collection aber mit json-schema validator (CustomerSchema)
 *   mongo-ref    adressen per stadt suchen, dann ref_* collections (MongoReferencedRepository)
 *   *-cloud      mongo / mongo-ref auf der cloud datenbank (CloudMongo, z.b. mongodb atlas),
 *                gleicher code, nur andere MongoDatabase (MongoTarget)
 *
 * alle methoden synchronized: es darf immer nur ein schritt gleichzeitig laufen
 */
@Slf4j
@Service
public class WriteOperations {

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
    private final CloudMongo cloud;

    /** eine mongodb (lokal oder cloud) mit den repositories und writern, die darauf arbeiten */
    record MongoTarget(MongoClient client, MongoDatabase db, MongoCustomerRepository repo,
                       MongoReferencedRepository refRepo, MongoTestDataWriter writer,
                       MongoReferencedTestDataWriter refWriter) {
    }

    private final MongoTarget localMongo;
    /** erst beim ersten cloud schritt aufgebaut (verbindung übers internet) */
    private MongoTarget cloudMongo;

    /** zuletzt generierter datensatz (nur einer, 100.000 kunden brauchen genug speicher) */
    private BenchmarkDataset dataset;
    /** schritt, für den prepare zuletzt gelaufen ist; execute verbraucht ihn (jede messung braucht ein prepare) */
    private String preparedFor;

    @Value("${spring.datasource.url:}")
    private String datasourceUrl = "";

    /** json-schema im normalbetrieb aktiv -> nach dem lauf wieder auf customers setzen */
    @Value("${app.mongodb.schema-validation:true}")
    private boolean schemaValidation = true;

    public WriteOperations(TestDataService testDataService,
                           JdbcTemplate jdbcTemplate,
                           PlatformTransactionManager transactionManager,
                           MongoClient mongoClient,
                           MongoDatabase mongoDatabase,
                           MongoCustomerRepository mongoCustomerRepository,
                           MongoReferencedRepository mongoReferencedRepository,
                           CloudMongo cloudMongo) {
        this.testDataService = testDataService;
        this.jdbcTemplate = jdbcTemplate;
        this.mongoClient = mongoClient;
        this.mongoDatabase = mongoDatabase;
        this.mongoRepository = mongoCustomerRepository;
        this.refRepository = mongoReferencedRepository;
        this.relWriter = new RelationalTestDataWriter(jdbcTemplate, new TransactionTemplate(transactionManager));
        this.mongoWriter = new MongoTestDataWriter(mongoDatabase, mongoCustomerRepository);
        this.refWriter = new MongoReferencedTestDataWriter(mongoDatabase, mongoReferencedRepository);
        this.cloud = cloudMongo;
        this.localMongo = new MongoTarget(mongoClient, mongoDatabase, mongoCustomerRepository,
                mongoReferencedRepository, mongoWriter, refWriter);
    }

    /** lokale mongodb oder cloud, je nach ziel (mongo-cloud, mongo-ref-cloud -> cloud) */
    MongoTarget mongo(String database) {
        if (!CloudMongo.isCloud(database)) {
            return localMongo;
        }
        if (cloudMongo == null) {
            MongoDatabase db = cloud.database();
            cloudMongo = new MongoTarget(cloud.client(), db, cloud.customerRepository(), cloud.referencedRepository(),
                    new MongoTestDataWriter(db, cloud.customerRepository()),
                    new MongoReferencedTestDataWriter(db, cloud.referencedRepository()));
        }
        return cloudMongo;
    }

    public boolean cloudAvailable() {
        return cloud.available();
    }

    /** cloud ziele gewählt, aber keine cloud konfiguriert -> IllegalArgumentException (400), bevor etwas startet */
    public void assertAvailable(BenchmarkConfig config) {
        if (config.includesCloud()) {
            cloud.requireAvailable();
        }
    }

    // ---------- die drei schritte einer messung ----------

    /**
     * nicht gemessen: host allowlist prüfen, datensatz bereitstellen, db leeren
     * (TRUNCATE bzw. collections droppen + leer neu anlegen), bei update/delete danach den
     * kompletten datensatz einfügen ("vor jedem test neu seeden")
     *
     * @return infos für das k6 log (filter stadt, betroffene kunden)
     */
    public synchronized Map<String, Object> prepare(WriteStep step) {
        // cloud: eigener, nur für den benchmark konfigurierter cluster -> keine host allowlist
        testDataService.assertTargetsAllowed(step.relational(),
                !step.relational() && !CloudMongo.isCloud(step.database()));
        preparedFor = null;
        BenchmarkDataset ds = dataset(step);
        if (step.relational()) {
            dropLeftoverIndexes();
        }
        wipeAndLoad(step.operation(), step.database(), ds);
        preparedFor = key(step);

        Map<String, Object> info = new LinkedHashMap<>();
        info.put("scale", ds.scale());
        info.put("filterCity", ds.filterCity());
        info.put("filterCustomers", ds.filterCustomers().size());
        return info;
    }

    /**
     * von k6 gemessen: nur die persistenz arbeit. braucht ein prepare für genau diesen schritt
     * direkt davor, sonst IllegalStateException (es wird dann nichts generiert oder eingefügt,
     * was die messung verfälschen würde)
     *
     * @return anzahl betroffener datensätze laut datenbank
     */
    public synchronized long execute(WriteStep step) {
        if (!key(step).equals(preparedFor)) {
            throw new IllegalStateException("vor execute muss prepare für denselben schritt laufen ("
                    + key(step) + ")");
        }
        preparedFor = null;
        return run(step.operation(), step.database(), dataset);
    }

    /**
     * nicht gemessen: prüft den db zustand gegen den datensatz, sonst IllegalStateException.
     * nach einem insert zusätzlich den speicherbedarf des datensatzes (storageBytes)
     *
     * @return records = anzahl betroffener kunden (spalte records im export),
     *         storageBytes = speicher in bytes (nur bei insert-operationen, sonst null)
     */
    public synchronized Map<String, Object> verify(WriteStep step) {
        if (step.affected() == null) {
            throw new IllegalArgumentException("affected fehlt (antwort von /execute mitschicken)");
        }
        if (dataset == null || !datasetMatches(dataset, step)) {
            throw new IllegalStateException("kein vorbereiteter datensatz für " + key(step));
        }
        long records = check(step.operation(), step.database(), dataset, step.affected());

        // speicher des datensatzes, nur nach einem insert relevant (nicht gemessen).
        // fehler hier dürfen den lauf nicht abbrechen -> null
        Long storage = null;
        if (step.operation().startsWith("insert")) {
            try {
                storage = storageBytes(step.database());
            } catch (Exception e) {
                log.warn("speicher für {} konnte nicht ermittelt werden: {}", step.database(), e.getMessage());
            }
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("records", records);
        result.put("storageBytes", storage);
        return result;
    }

    /**
     * nach dem lauf: json-schema auf customers wieder aktivieren (das ziel "mongo" legt die
     * collection ohne validator an) und den datensatz freigeben
     */
    public synchronized void finish(List<String> databases) {
        dataset = null;
        preparedFor = null;
        if (!schemaValidation || !(databases.contains("mongo") || databases.contains("mongo-schema"))) {
            return;
        }
        try {
            CustomerSchema.apply(mongoDatabase, MongoCustomerRepository.COLLECTION_NAME);
        } catch (Exception e) {
            log.warn("JSON-Schema konnte nach dem lauf nicht wieder aktiviert werden: {}", e.getMessage());
        }
    }

    // ---------- datensatz ----------

    private BenchmarkDataset dataset(WriteStep step) {
        if (dataset == null || !datasetMatches(dataset, step)) {
            dataset = null; // alten datensatz vor dem generieren freigeben
            long g = System.nanoTime();
            dataset = BenchmarkDataset.generate(step.seed(), step.scale(), step.chunkSize());
            log.info("Datensatz scale={} generiert in {} ms (nicht gemessen)", step.scale(),
                    (System.nanoTime() - g) / 1_000_000);
        }
        return dataset;
    }

    private static boolean datasetMatches(BenchmarkDataset ds, WriteStep step) {
        return ds.seed() == step.seed() && ds.scale() == step.scale() && ds.chunkSize() == step.chunkSize();
    }

    private static String key(WriteStep step) {
        return step.operation() + "|" + step.database() + "|" + step.scale() + "|" + step.seed() + "|" + step.chunkSize();
    }

    /**
     * TRUNCATE behält indexe. der query-benchmark (BenchmarkRunner, variante "mit index") legt
     * zusätzliche indexe auf customer an -> entfernen, damit rel nur mit den
     * schema-indexen (pk, unique, aus flyway) gemessen wird, wie mongo (collections werden neu angelegt)
     */
    private void dropLeftoverIndexes() {
        jdbcTemplate.execute("DROP INDEX IF EXISTS bench_customer_city_idx");
        jdbcTemplate.execute("DROP INDEX IF EXISTS bench_customer_nick_idx");
    }

    // ---------- pro operation und datenbank: vorbereiten / ausführen / prüfen ----------

    void wipeAndLoad(String operation, String database, BenchmarkDataset dataset) {
        switch (CloudMongo.base(database)) {
            case "rel" -> relWriter.wipe();
            case "mongo" -> mongo(database).writer().wipe(false);
            case "mongo-schema" -> mongo(database).writer().wipe(true);
            case "mongo-ref" -> mongo(database).refWriter().wipe();
            default -> throw new IllegalArgumentException("unbekannte datenbank " + database);
        }
        // cloud (free tier, 512 MB): auch das andere modell leeren, damit dort immer nur ein datensatz liegt
        if (CloudMongo.isCloud(database)) {
            if ("mongo".equals(CloudMongo.base(database))) {
                mongo(database).refWriter().wipe();
            } else {
                mongo(database).writer().wipe(false);
            }
        }
        // insert-varianten brauchen keinen vorab datensatz (prepare füllt nur für update/delete)
        if (!operation.startsWith("insert")) {
            insertAll(database, dataset);
        }
    }

    long run(String operation, String database, BenchmarkDataset dataset) {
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

    long check(String operation, String database, BenchmarkDataset dataset, long affected) {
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
                if (!"mongo-ref".equals(CloudMongo.base(database))) {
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
        switch (CloudMongo.base(database)) {
            case "rel" -> {
                relWriter.writeCatalog(dataset.catalog());
                for (List<TestData.Customer> customers : BenchmarkDataset.chunks(dataset.customers(), chunk)) {
                    relWriter.writeCustomers(customers);
                }
            }
            case "mongo", "mongo-schema" -> {
                for (List<CustomerDocument> docs : BenchmarkDataset.chunks(dataset.documents(), chunk)) {
                    mongo(database).writer().writeDocuments(docs);
                }
            }
            case "mongo-ref" -> {
                mongo(database).refWriter().writeCatalog(dataset.stores());
                for (List<CustomerDocument> docs : BenchmarkDataset.chunks(dataset.documents(), chunk)) {
                    mongo(database).refWriter().writeDocuments(docs);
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
        switch (CloudMongo.base(database)) {
            case "rel" -> {
                relWriter.writeCatalog(dataset.catalog());
                for (TestData.Customer customer : dataset.customers()) {
                    relWriter.writeCustomers(List.of(customer));
                }
            }
            case "mongo", "mongo-schema" -> {
                for (CustomerDocument doc : dataset.documents()) {
                    mongo(database).repo().insert(doc);
                }
            }
            case "mongo-ref" -> {
                mongo(database).refWriter().writeCatalog(dataset.stores());
                for (CustomerDocument doc : dataset.documents()) {
                    mongo(database).refWriter().writeDocuments(List.of(doc));
                }
            }
            default -> throw new IllegalArgumentException("unbekannte datenbank " + database);
        }
    }

    // ---------- update / delete ----------

    private long updateByCity(String database, String city) {
        return switch (CloudMongo.base(database)) {
            case "rel" -> jdbcTemplate.update("update customer set last_name = ? where address_city = ?",
                    NEW_LAST_NAME, city);
            case "mongo", "mongo-schema" -> mongo(database).db().getCollection(MongoCustomerRepository.COLLECTION_NAME)
                    .updateMany(Filters.eq("address.city", city), Updates.set("lastName", NEW_LAST_NAME))
                    .getModifiedCount();
            // referenziert: stadt steht in ref_addresses -> erst adress ids holen (wie ein join), dann kunden ändern
            case "mongo-ref" -> mongo(database).db().getCollection(MongoReferencedRepository.CUSTOMERS)
                    .updateMany(Filters.in("addressId", addressIdsInCity(database, city)), Updates.set("lastName", NEW_LAST_NAME))
                    .getModifiedCount();
            default -> throw new IllegalArgumentException("unbekannte datenbank " + database);
        };
    }

    private long updateAll(String database) {
        return switch (CloudMongo.base(database)) {
            case "rel" -> jdbcTemplate.update("update customer set last_name = ?", NEW_LAST_NAME);
            case "mongo", "mongo-schema" -> mongo(database).repo().updateLastNameAll(NEW_LAST_NAME);
            case "mongo-ref" -> mongo(database).refRepo().updateLastNameAll(NEW_LAST_NAME);
            default -> throw new IllegalArgumentException("unbekannte datenbank " + database);
        };
    }

    private long deleteByCity(String database, String city) {
        return switch (CloudMongo.base(database)) {
            // ein statement: placements -> bestellungen, billings, kunden (fk prüfung am statement ende)
            case "rel" -> jdbcTemplate.update("""
                    with c as (select id from customer where address_city = ?),
                         p as (delete from order_placement where customer_id in (select id from c) returning order_id),
                         o as (delete from orders where id in (select order_id from p)),
                         b as (delete from billing_information where customer_id in (select id from c))
                    delete from customer where id in (select id from c)
                    """, city);
            // ein dokument pro kunde, alles eingebettet
            case "mongo", "mongo-schema" -> mongo(database).repo().deleteByCity(city);
            // kunden + adressen + billings + placements + bestellungen (summe aller gelöschten dokumente)
            case "mongo-ref" -> mongo(database).refRepo().deleteByCity(city);
            default -> throw new IllegalArgumentException("unbekannte datenbank " + database);
        };
    }

    private List<Long> addressIdsInCity(String database, String city) {
        List<Long> ids = new ArrayList<>();
        mongo(database).db().getCollection(MongoReferencedRepository.ADDRESSES)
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
    Long storageBytes(String database) {
        return switch (CloudMongo.base(database)) {
            case "rel" -> jdbcTemplate.queryForObject("""
                    select coalesce(sum(pg_total_relation_size(c.oid)), 0)
                    from pg_class c
                    join pg_namespace n on n.oid = c.relnamespace
                    where n.nspname = 'public' and c.relname in (%s)
                    """.formatted(String.join(", ",
                            RelationalTestDataWriter.TABLES.stream().map(t -> "'" + t + "'").toList())),
                    Long.class);
            case "mongo", "mongo-schema" -> collectionStorage(mongo(database).db(), MongoCustomerRepository.COLLECTION_NAME);
            case "mongo-ref" -> MongoReferencedRepository.ALL_COLLECTIONS.stream()
                    .mapToLong(name -> collectionStorage(mongo(database).db(), name)).sum();
            default -> null;
        };
    }

    private static long collectionStorage(MongoDatabase db, String name) {
        Document stats = db.runCommand(new Document("collStats", name));
        return number(stats, "size") + number(stats, "totalIndexSize");
    }

    private static long number(Document doc, String key) {
        Object v = doc.get(key);
        return v instanceof Number n ? n.longValue() : 0;
    }

    // ---------- prüfen ----------

    private Map<String, Long> expectedAfterInsert(String database, BenchmarkDataset dataset) {
        return switch (CloudMongo.base(database)) {
            case "rel" -> dataset.expectedRelationalRows();
            case "mongo", "mongo-schema" -> Map.of(MongoCustomerRepository.COLLECTION_NAME, (long) dataset.scale());
            case "mongo-ref" -> dataset.expectedReferencedCounts();
            default -> throw new IllegalArgumentException("unbekannte datenbank " + database);
        };
    }

    private Map<String, Long> expectedAfterDelete(String database, BenchmarkDataset dataset) {
        return switch (CloudMongo.base(database)) {
            case "rel" -> dataset.expectedRelationalRowsAfterDelete();
            case "mongo", "mongo-schema" -> Map.of(MongoCustomerRepository.COLLECTION_NAME,
                    (long) dataset.scale() - dataset.filterCustomers().size());
            case "mongo-ref" -> dataset.expectedReferencedCountsAfterDelete();
            default -> throw new IllegalArgumentException("unbekannte datenbank " + database);
        };
    }

    private Map<String, Long> actualCounts(String database) {
        return switch (CloudMongo.base(database)) {
            case "rel" -> relWriter.rowCounts();
            case "mongo", "mongo-schema" -> Map.of(MongoCustomerRepository.COLLECTION_NAME, mongo(database).writer().count());
            case "mongo-ref" -> mongo(database).refWriter().counts();
            default -> throw new IllegalArgumentException("unbekannte datenbank " + database);
        };
    }

    /** kunden mit dem neuen nachnamen */
    private long countUpdated(String database) {
        return switch (CloudMongo.base(database)) {
            case "rel" -> jdbcTemplate.queryForObject("select count(*) from customer where last_name = ?",
                    Long.class, NEW_LAST_NAME);
            case "mongo", "mongo-schema" -> mongo(database).db().getCollection(MongoCustomerRepository.COLLECTION_NAME)
                    .countDocuments(Filters.eq("lastName", NEW_LAST_NAME));
            case "mongo-ref" -> mongo(database).db().getCollection(MongoReferencedRepository.CUSTOMERS)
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

    // ---------- rahmenbedingungen für den export ----------

    /**
     * db versionen + durability (postgres synchronous_commit, mongo write concern) + schreibpfad
     * fehler beim abfragen brechen nichts ab, der wert wird dann "n/a (...)"
     */
    public Map<String, String> describeEnvironment(BenchmarkConfig config) {
        Map<String, String> env = new LinkedHashMap<>();
        env.put("javaVersion", System.getProperty("java.version"));
        env.put("timing", "k6 (http_req duration von POST /tests/write/execute, inkl. HTTP)");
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
        if (config.includesCloud()) {
            MongoTarget c = mongo("mongo-cloud");
            env.put("cloudMongoVersion", safe(() -> admin(c, "buildInfo").getString("version")));
            env.put("cloudMongoTopology", safe(() -> {
                Document hello = admin(c, "hello");
                return hello.containsKey("setName") ? "replicaSet " + hello.getString("setName") : "standalone";
            }));
            env.put("cloudMongoWriteConcernClient", safe(() -> c.db().getWriteConcern().toString()));
            env.put("cloudMongoWriteConcernServerDefault", safe(() -> {
                try {
                    Document res = admin(c, "getDefaultRWConcern");
                    Object wc = res.get("defaultWriteConcern");
                    return (wc instanceof Document d ? d.toJson() : String.valueOf(wc))
                            + " (source=" + res.get("defaultWriteConcernSource") + ")";
                } catch (Exception e) {
                    // atlas free tier erlaubt das kommando nicht. replica set ab mongodb 5.0: implizit w:majority
                    return "implizit w:majority (replica set, getDefaultRWConcern im free tier nicht erlaubt)";
                }
            }));
            // netzwerk latenz app -> cloud: median von 10 pings (ein round trip ohne db arbeit)
            env.put("cloudPingMedianMs", safe(() -> {
                long[] us = new long[10];
                for (int i = 0; i < us.length; i++) {
                    long t = System.nanoTime();
                    admin(c, "ping");
                    us[i] = (System.nanoTime() - t) / 1_000;
                }
                java.util.Arrays.sort(us);
                return String.format(java.util.Locale.ROOT, "%.1f", (us[4] + us[5]) / 2000.0);
            }));
        }
        return env;
    }

    private static Document admin(MongoTarget target, String command) {
        return target.client().getDatabase("admin").runCommand(new Document(command, 1));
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
