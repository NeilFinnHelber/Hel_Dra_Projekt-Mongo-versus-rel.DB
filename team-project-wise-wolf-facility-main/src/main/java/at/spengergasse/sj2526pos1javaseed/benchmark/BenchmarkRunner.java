package at.spengergasse.sj2526pos1javaseed.benchmark;

import at.spengergasse.sj2526pos1javaseed.benchmark.jpa.JpaPersistenceRepository;
import at.spengergasse.sj2526pos1javaseed.nosql.CloudMongo;
import at.spengergasse.sj2526pos1javaseed.nosql.MongoCustomerRepository;
import at.spengergasse.sj2526pos1javaseed.nosql.model.CustomerDocument;
import at.spengergasse.sj2526pos1javaseed.nosql.ref.MongoReferencedRepository;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.IndexOptions;
import com.mongodb.client.model.Indexes;
import com.mongodb.client.model.Sorts;
import jakarta.annotation.PreDestroy;
import org.bson.Document;
import org.bson.conversions.Bson;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Pattern;

/**
 * testrunner für den mongo vs relational benchmark
 *
 * - POST /tests/run legt ein BenchmarkResult an und startet async
 *   (eigener single thread pool, tests laufen hintereinander,
 *   request läuft nicht in timeout)
 * - GET /tests/results liefert alle läufe
 * - vor jedem lauf werden die benchmark daten zurückgesetzt,
 *   damit die ergebnisse vergleichbar sind
 *
 * Ablauf pro lauf:
 * - index anlegen oder droppen (je nach variante)
 * - scale customer docs generieren (ids ab max(id)+1,
 *   damit wiederholte läufe nicht kollidieren)
 * - alle PersistenceRepository operationen nacheinander timen
 *
 * cloud: database mongo-cloud / mongo-ref-cloud = gleicher lauf auf der cloud datenbank
 * (CloudMongo, z.b. mongodb atlas). dort wird vorher alles gelöscht (free tier speicherlimit,
 * die cloud db gehört nur dem benchmark)
 *
 * hinweis: generierte docs nutzen eigene stadt "Benchmarkstadt",
 * damit findByCity + deleteByCity die seed daten nicht mitnehmen
 * (updateLastNameAll trifft trotzdem alles, ist so definiert)
 */
@Service
public class BenchmarkRunner {

    private static final Logger log = LoggerFactory.getLogger(BenchmarkRunner.class);

    private static final String BENCH_CITY = "Benchmarkstadt";
    private static final int FIND_LIMIT = 1000;
    private static final int INSERT_BATCH_SIZE = 500;
    private static final int DEFAULT_SCALE = 1000;
    private static final int MAX_SCALE = 100_000;

    private static final String[] FIRST_NAMES = {"Anna", "Ben", "Clara", "David", "Elena", "Felix", "Greta"};
    private static final String[] LAST_NAMES = {"Huber", "Gruber", "Bauer", "Wagner", "Moser", "Pichler"};
    private static final String[] PERMISSIONS = {"Customer", "Customer", "Customer", "Admin", "Employee"};

    private final JpaPersistenceRepository jpaRepository;
    private final MongoCustomerRepository mongoRepository;
    private final MongoReferencedRepository refRepository;
    private final MongoDatabase mongoDatabase;
    private final JdbcTemplate jdbcTemplate;
    private final CloudMongo cloud;

    // single thread: tests müssen hintereinander laufen (issue vorgabe)
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final List<BenchmarkResult> results = new CopyOnWriteArrayList<>();
    private final AtomicLong idSeq = new AtomicLong();

    public BenchmarkRunner(JpaPersistenceRepository jpaRepository,
                           MongoCustomerRepository mongoRepository,
                           MongoReferencedRepository refRepository,
                           MongoDatabase mongoDatabase,
                           JdbcTemplate jdbcTemplate,
                           CloudMongo cloud) {
        this.jpaRepository = jpaRepository;
        this.mongoRepository = mongoRepository;
        this.refRepository = refRepository;
        this.mongoDatabase = mongoDatabase;
        this.jdbcTemplate = jdbcTemplate;
        this.cloud = cloud;
    }

    /** lokale mongodb oder cloud (ziele *-cloud) */
    private MongoDatabase db(String database) {
        return CloudMongo.isCloud(database) ? cloud.database() : mongoDatabase;
    }

    /** startet lauf async, gibt result sofort zurück (status RUNNING) */
    public BenchmarkResult startRun(BenchmarkRunRequest request) {
        String database = normalize(request != null ? request.database() : null);
        int scale = request != null && request.scale() != null
                ? Math.min(Math.max(request.scale(), 1), MAX_SCALE)
                : DEFAULT_SCALE;
        boolean index = request != null && Boolean.TRUE.equals(request.index());

        BenchmarkResult result = new BenchmarkResult(idSeq.incrementAndGet(), database, scale, index);
        results.add(result);
        executor.submit(() -> execute(result));
        return result;
    }

    public List<BenchmarkResult> results() {
        return List.copyOf(results);
    }

    /**
     * compare lauf(e): gleicher datensatz in beide dbs,
     * 4 find varianten auf beiden seiten timen + ergebnisanzahl vergleichen
     * eine BenchmarkResult pro skalierung, laufen hintereinander (single thread)
     */
    public List<BenchmarkResult> startCompare(CompareRunRequest request) {
        List<Integer> scales = normalizeScales(request);
        List<Boolean> indexVariants = normalizeIndexVariants(request);
        List<BenchmarkResult> out = new ArrayList<>();
        for (int s : scales) {
            for (boolean idx : indexVariants) {
                BenchmarkResult result =
                        new BenchmarkResult(idSeq.incrementAndGet(), "both", s, idx);
                result.setType("compare");
                results.add(result);
                out.add(result);
                executor.submit(() -> executeCompare(result));
            }
        }
        return out;
    }

    /**
     * index param: null -> beide varianten (mit + ohne) für direkten vergleich,
     * gesetzt -> nur die gewählte variante
     */
    private List<Boolean> normalizeIndexVariants(CompareRunRequest request) {
        if (request != null && request.index() != null) {
            return List.of(request.index());
        }
        return List.of(false, true);
    }

    private List<Integer> normalizeScales(CompareRunRequest request) {
        if (request != null && request.scales() != null && !request.scales().isEmpty()) {
            return request.scales().stream()
                    .filter(Objects::nonNull)
                    .map(s -> Math.min(Math.max(s, 1), MAX_SCALE))
                    .toList();
        }
        int scale = request != null && request.scale() != null
                ? request.scale()
                : DEFAULT_SCALE;
        return List.of(Math.min(Math.max(scale, 1), MAX_SCALE));
    }

    @PreDestroy
    void shutdown() {
        executor.shutdownNow();
    }

    // ---------- ausführung ----------

    private void execute(BenchmarkResult result) {
        try {
            if (CloudMongo.isCloud(result.getDatabase())) {
                cloud.requireAvailable();
            }
            PersistenceRepository repo = switch (result.getDatabase()) {
                case "mongo" -> mongoRepository;
                case "mongo-ref" -> refRepository;
                case "mongo-cloud" -> cloud.customerRepository();
                case "mongo-ref-cloud" -> cloud.referencedRepository();
                default -> jpaRepository;
            };

            // db zurücksetzen vor jedem lauf, sonst sind zeiten nicht vergleichbar
            resetBenchmarkData(result.getDatabase());

            applyIndex(result.getDatabase(), result.isIndexVariant());

            long base = idBase(result.getDatabase());
            List<CustomerDocument> docs = generateDocuments(result.getScale(), base);
            int batchSize = Math.min(INSERT_BATCH_SIZE, result.getScale());
            int limit = Math.min(FIND_LIMIT, result.getScale());

            Map<String, Long> timings = new LinkedHashMap<>();

            timings.put("insertBatchMs", time(() -> repo.insertBatch(docs, batchSize)));

            String firstNickname = "bench.user." + (base + 1);
            timings.put("findAllMs", time(() -> repo.findAll(limit)));
            timings.put("findByCityMs", time(() -> repo.findByCity(BENCH_CITY, limit)));
            timings.put("findByCityProjectionMs", time(() -> repo.findByCityProjection(BENCH_CITY, limit)));
            timings.put("findByCityProjectionSortedMs",
                    time(() -> repo.findByCityProjectionSorted(BENCH_CITY, true, limit)));
            // aggregation wie im compare lauf (summe order totals pro stadt)
            timings.put("aggregationMs", time(repo::sumOrderTotalsByCity));
            timings.put("updateLastNameByNicknameMs",
                    time(() -> repo.updateLastNameByNickname(firstNickname, "Benchmark")));
            timings.put("updateLastNameAllMs", time(() -> repo.updateLastNameAll("BenchmarkAll")));
            timings.put("deleteByCityMs", time(() -> repo.deleteByCity(BENCH_CITY)));

            result.finish(timings, docs.size());
            log.info("benchmark run {} ({}, scale={}, index={}) finished: {}",
                    result.getId(), result.getDatabase(), result.getScale(),
                    result.isIndexVariant(), timings);
        } catch (Exception e) {
            log.error("benchmark run {} failed", result.getId(), e);
            result.fail(e.getMessage());
        }
    }

    private static long time(Runnable r) {
        long t0 = System.nanoTime();
        r.run();
        return (System.nanoTime() - t0) / 1_000_000;
    }

    private static String normalize(String database) {
        if (database == null) {
            return "rel";
        }
        String d = database.toLowerCase();
        String cloudSuffix = d.contains("cloud") ? "-cloud" : "";
        // referenz-variante: mongo-normalisiert, z.b. "mongo-ref", "ref", "referencing"
        if (d.contains("ref") || d.contains("referen")) {
            return "mongo-ref" + cloudSuffix;
        }
        if (d.contains("mongo")) {
            return "mongo" + cloudSuffix;
        }
        return "rel";
    }

    // ---------- compare durchlauf ----------

    private static final String[] FIND_VARIANTS = {
            "findAll", "findByCity", "findByCityProjection", "findByCityProjectionSorted"
    };

    private void executeCompare(BenchmarkResult result) {
        int scale = result.getScale();
        try {
            // alle drei dbs resetten, sonst sind ergebnisse nicht vergleichbar
            resetBenchmarkData("rel");
            resetBenchmarkData("mongo");
            resetBenchmarkData("mongo-ref");
            // index varianten kommen aus dem request (mit/ohne index)
            applyIndex("rel", result.isIndexVariant());
            applyIndex("mongo", result.isIndexVariant());
            applyIndex("mongo-ref", result.isIndexVariant());

            // gleiche id basis für alle drei seiten, sonst unterschiedliche docs
            // (mongo-ref muss mit rein, sonst kollidieren die ids dort -> duplicate key)
            long base = Math.max(Math.max(idBase("rel"), idBase("mongo")), idBase("mongo-ref"));
            List<CustomerDocument> docs = generateDocuments(scale, base);
            int batchSize = Math.min(INSERT_BATCH_SIZE, scale);
            // limit > scale + seed, damit findAll auf rel nicht gecappt wird
            int limit = scale + 10_000;

            // basis zähler VOR dem insert (findAll hat auf rel seed rows)
            Map<String, long[]> baseCounts = new LinkedHashMap<>();
            for (String v : FIND_VARIANTS) {
                long rb = findVariant(jpaRepository, v, limit).size();
                long mb = findVariant(mongoRepository, v, limit).size();
                long fb = findVariant(refRepository, v, limit).size();
                baseCounts.put(v, new long[]{rb, mb, fb});
            }

            Map<String, Long> timings = new LinkedHashMap<>();
            timings.put("rel.insertBatchMs", time(() -> jpaRepository.insertBatch(docs, batchSize)));
            timings.put("mongo.insertBatchMs", time(() -> mongoRepository.insertBatch(docs, batchSize)));
            timings.put("mongo-ref.insertBatchMs", time(() -> refRepository.insertBatch(docs, batchSize)));

            Map<String, Long> relCounts = new LinkedHashMap<>();
            Map<String, Long> mongoCounts = new LinkedHashMap<>();
            Map<String, Long> refCounts = new LinkedHashMap<>();
            Map<String, Boolean> variantMatches = new LinkedHashMap<>();
            boolean allMatch = true;

            for (String v : FIND_VARIANTS) {
                long[] basePair = baseCounts.get(v);

                long t0 = System.nanoTime();
                long relCount = findVariant(jpaRepository, v, limit).size();
                long relMs = (System.nanoTime() - t0) / 1_000_000;

                t0 = System.nanoTime();
                long mongoCount = findVariant(mongoRepository, v, limit).size();
                long mongoMs = (System.nanoTime() - t0) / 1_000_000;

                t0 = System.nanoTime();
                long refCount = findVariant(refRepository, v, limit).size();
                long refMs = (System.nanoTime() - t0) / 1_000_000;

                timings.put("rel." + v + "Ms", relMs);
                timings.put("mongo." + v + "Ms", mongoMs);
                timings.put("mongo-ref." + v + "Ms", refMs);
                relCounts.put(v, relCount);
                mongoCounts.put(v, mongoCount);
                refCounts.put(v, refCount);

                // delta zum basis zähler, weil rel seed rows hat und mongo nicht
                // referenz-variante muss das gleiche delta liefern wie die anderen
                boolean match = (relCount - basePair[0]) == (mongoCount - basePair[1])
                        && (mongoCount - basePair[1]) == (refCount - basePair[2]);
                variantMatches.put(v, match);
                allMatch &= match;
            }

            // ---------- aggregation: summe order totals pro stadt ----------
            // mongo: $unwind + $group, jpa: group by + sum (identisches ergebnis)
            // vergleich über benchmarkstadt bucket, weil rel seed daten hat
            // die mongo seite nicht kennt
            long t0 = System.nanoTime();
            Map<String, BigDecimal> relAgg = jpaRepository.sumOrderTotalsByCity();
            long relAggMs = (System.nanoTime() - t0) / 1_000_000;

            t0 = System.nanoTime();
            Map<String, BigDecimal> mongoAgg = mongoRepository.sumOrderTotalsByCity();
            long mongoAggMs = (System.nanoTime() - t0) / 1_000_000;

            t0 = System.nanoTime();
            Map<String, BigDecimal> refAgg = refRepository.sumOrderTotalsByCity();
            long refAggMs = (System.nanoTime() - t0) / 1_000_000;

            timings.put("rel.aggregationMs", relAggMs);
            timings.put("mongo.aggregationMs", mongoAggMs);
            timings.put("mongo-ref.aggregationMs", refAggMs);

            BigDecimal relBench = relAgg.get(BENCH_CITY);
            BigDecimal mongoBench = mongoAgg.get(BENCH_CITY);
            BigDecimal refBench = refAgg.get(BENCH_CITY);
            boolean aggMatch = relBench != null && mongoBench != null && refBench != null
                    && relBench.subtract(mongoBench).abs()
                            .compareTo(new BigDecimal("0.01")) <= 0
                    && mongoBench.subtract(refBench).abs()
                            .compareTo(new BigDecimal("0.01")) <= 0;
            variantMatches.put("aggregation", aggMatch);
            result.setAggregationOutcome(relAgg, mongoAgg, refAgg);

            result.setCompareOutcome(relCounts, mongoCounts, refCounts, variantMatches, allMatch);
            result.finish(timings, docs.size());
            log.info("compare run {} (scale={}) finished: match={}, timings={}",
                    result.getId(), scale, allMatch, timings);
        } catch (Exception e) {
            log.error("compare run {} failed", result.getId(), e);
            result.fail(e.getMessage());
        }
    }

    /** führt je nach name die passende find variantie aus */
    private static List<?> findVariant(PersistenceRepository repo, String variant, int limit) {
        return switch (variant) {
            case "findAll" -> repo.findAll(limit);
            case "findByCity" -> repo.findByCity(BENCH_CITY, limit);
            case "findByCityProjection" -> repo.findByCityProjection(BENCH_CITY, limit);
            case "findByCityProjectionSorted" ->
                    repo.findByCityProjectionSorted(BENCH_CITY, true, limit);
            default -> throw new IllegalArgumentException("unbekannte variant " + variant);
        };
    }

    // ---------- reset ----------

    /**
     * löscht nur benchmark daten (bench.user.* / Benchmarkstadt),
     * seed daten bleiben unangetastet
     */
    private void resetBenchmarkData(String database) {
        if (CloudMongo.isCloud(database)) {
            // cloud db gehört nur dem benchmark: alles weg (auch das andere modell), wegen speicherlimit
            MongoDatabase c = db(database);
            c.getCollection(MongoCustomerRepository.COLLECTION_NAME).drop();
            for (String name : MongoReferencedRepository.ALL_COLLECTIONS) {
                c.getCollection(name).drop();
            }
            return;
        }
        if ("mongo-ref".equals(database)) {
            // referenz modell: erst ids sammeln, dann kinder vor parents loeschen.
            // id scheme: addressId == customerId, orderId = customer id (1:1 pro doc)
            MongoCollection<Document> customers =
                    mongoDatabase.getCollection(MongoReferencedRepository.CUSTOMERS);
            MongoCollection<Document> placements =
                    mongoDatabase.getCollection(MongoReferencedRepository.PLACEMENTS);

            Bson benchCustomer = Filters.regex("nickname", Pattern.compile("^bench\\.user\\."));
            List<Long> customerIds = customers.find(benchCustomer)
                    .projection(com.mongodb.client.model.Projections.include("_id"))
                    .into(new ArrayList<>())
                    .stream()
                    .map(d -> d.get("_id"))
                    .filter(java.util.Objects::nonNull)
                    .map(v -> ((Number) v).longValue())
                    .toList();

            // order ids aus den placements (placements.customerId -> orderId)
            List<Long> orderIds = new ArrayList<>();
            for (int i = 0; i < customerIds.size(); i += 10_000) {
                List<Long> chunk = customerIds.subList(i, Math.min(i + 10_000, customerIds.size()));
                placements.find(Filters.in("customerId", chunk))
                        .projection(com.mongodb.client.model.Projections.include("orderId"))
                        .forEach(d -> {
                            Object oid = d.get("orderId");
                            if (oid instanceof Number n) orderIds.add(n.longValue());
                        });
            }

            // kind vor parent
            deleteIn(customerIds, MongoReferencedRepository.BILLINGS, "customerId");
            deleteIn(customerIds, MongoReferencedRepository.PLACEMENTS, "customerId");
            deleteIn(orderIds, MongoReferencedRepository.ORDERS, "_id");
            deleteIn(customerIds, MongoReferencedRepository.ADDRESSES, "_id");
            customers.deleteMany(benchCustomer);

            // shared katalog komplett weg, wird pro insertBatch neu aufgebaut
            for (String name : List.of(
                    MongoReferencedRepository.STORES,
                    MongoReferencedRepository.FILMS,
                    MongoReferencedRepository.SERIES,
                    MongoReferencedRepository.STORE_FILMS,
                    MongoReferencedRepository.STORE_SERIES)) {
                mongoDatabase.getCollection(name).deleteMany(new Document());
            }
        } else if ("mongo".equals(database)) {
            MongoCollection<Document> collection =
                    mongoDatabase.getCollection(MongoCustomerRepository.COLLECTION_NAME);
            collection.deleteMany(Filters.or(
                    Filters.eq("address.city", BENCH_CITY),
                    Filters.regex("nickname", Pattern.compile("^bench\\.user\\."))));
        } else {
            // fk reihenfolge: kinder vor parent (placements, billings, dann customer)
            jdbcTemplate.update(
                    "delete from order_placement where customer_id in "
                            + "(select id from customer where nickname like 'bench.user.%')");
            jdbcTemplate.update(
                    "delete from billing_information where customer_id in "
                            + "(select id from customer where nickname like 'bench.user.%')");
            jdbcTemplate.update("delete from customer where nickname like 'bench.user.%'");
        }
    }

    // ---------- index varianten ----------

    private void applyIndex(String database, boolean withIndex) {
        String base = CloudMongo.base(database);
        MongoDatabase mdb = db(database);
        if ("mongo-ref".equals(base)) {
            // index auf den feldern die in den finds/updates gebraucht werden:
            // addresses.city (lookup filter), customers.nickname (sort+update),
            // customers.addressId + placements/billings.customerId (joins)
            applyRefIndex(mdb, withIndex, MongoReferencedRepository.ADDRESSES,
                    Indexes.ascending("city"), "ref_addr_city_idx");
            applyRefIndex(mdb, withIndex, MongoReferencedRepository.CUSTOMERS,
                    Indexes.ascending("nickname"), "ref_cust_nick_idx");
            applyRefIndex(mdb, withIndex, MongoReferencedRepository.CUSTOMERS,
                    Indexes.ascending("addressId"), "ref_cust_addr_idx");
            applyRefIndex(mdb, withIndex, MongoReferencedRepository.PLACEMENTS,
                    Indexes.ascending("customerId"), "ref_place_cust_idx");
            applyRefIndex(mdb, withIndex, MongoReferencedRepository.BILLINGS,
                    Indexes.ascending("customerId"), "ref_bill_cust_idx");
        } else if ("mongo".equals(base)) {
            MongoCollection<Document> collection =
                    mdb.getCollection(MongoCustomerRepository.COLLECTION_NAME);
            if (withIndex) {
                collection.createIndex(Indexes.ascending("address.city"),
                        new IndexOptions().name("bench_city_idx"));
                collection.createIndex(Indexes.ascending("nickname"),
                        new IndexOptions().name("bench_nick_idx"));
            } else {
                dropIndexQuietly(collection, "bench_city_idx");
                dropIndexQuietly(collection, "bench_nick_idx");
            }
        } else {
            if (withIndex) {
                jdbcTemplate.execute(
                        "CREATE INDEX IF NOT EXISTS bench_customer_city_idx ON customer(address_city)");
                jdbcTemplate.execute(
                        "CREATE INDEX IF NOT EXISTS bench_customer_nick_idx ON customer(nickname)");
            } else {
                jdbcTemplate.execute("DROP INDEX IF EXISTS bench_customer_city_idx");
                jdbcTemplate.execute("DROP INDEX IF EXISTS bench_customer_nick_idx");
            }
        }
    }

    private void dropIndexQuietly(MongoCollection<Document> collection, String name) {
        try {
            collection.dropIndex(name);
        } catch (Exception ignored) {
            // index existiert nicht, passt
        }
    }

    /** deleteMany mit {$in: ids} in chunks */
    private void deleteIn(List<Long> ids, String collectionName, String field) {
        if (ids.isEmpty()) return;
        MongoCollection<Document> collection = mongoDatabase.getCollection(collectionName);
        for (int i = 0; i < ids.size(); i += 10_000) {
            collection.deleteMany(Filters.in(field,
                    ids.subList(i, Math.min(i + 10_000, ids.size()))));
        }
    }

    // ---------- id basis ----------

    private void applyRefIndex(MongoDatabase mdb, boolean withIndex, String collectionName, Bson indexKeys, String name) {
        MongoCollection<Document> collection = mdb.getCollection(collectionName);
        if (withIndex) {
            collection.createIndex(indexKeys, new IndexOptions().name(name));
        } else {
            dropIndexQuietly(collection, name);
        }
    }

    /** höchste vorhandene id, damit neue docs nicht mit bestehenden kollidieren */
    private long idBase(String database) {
        String base = CloudMongo.base(database);
        if ("mongo-ref".equals(base)) {
            MongoCollection<Document> collection =
                    db(database).getCollection(MongoReferencedRepository.CUSTOMERS);
            Document last = collection.find()
                    .sort(Sorts.descending("_id"))
                    .limit(1)
                    .first();
            Object id = last != null ? last.get("_id") : null;
            return id instanceof Number n ? n.longValue() : 0L;
        }
        if ("mongo".equals(base)) {
            MongoCollection<Document> collection =
                    db(database).getCollection(MongoCustomerRepository.COLLECTION_NAME);
            Document last = collection.find()
                    .sort(Sorts.descending("_id"))
                    .limit(1)
                    .first();
            Object id = last != null ? last.get("_id") : null;
            return id instanceof Number n ? n.longValue() : 0L;
        }
        Long max = jdbcTemplate.queryForObject(
                "select coalesce(max(id), 0) from customer", Long.class);
        return max != null ? max : 0L;
    }

    // ---------- doc generierung ----------

    private List<CustomerDocument> generateDocuments(int scale, long idBase) {
        // store wird pro placement komplett eingebettet (unlogisch, aber
        // genau der punkt: gleiche daten, embedded vs normalized)
        CustomerDocument.StoreJson store = benchStore();
        List<CustomerDocument> docs = new ArrayList<>(scale);
        for (int i = 0; i < scale; i++) {
            long id = idBase + i + 1;
            docs.add(new CustomerDocument(
                    id,
                    "bench.user." + id,
                    "bench.user." + id + "@example.com",
                    FIRST_NAMES[i % FIRST_NAMES.length],
                    LAST_NAMES[i % LAST_NAMES.length] + id,
                    PERMISSIONS[i % PERMISSIONS.length],
                    new CustomerDocument.AddressJson(
                            "Benchmarkstraße " + (i % 200 + 1),
                            BENCH_CITY,
                            String.format("%04d", 1000 + i % 9000),
                            "Austria"),
                    List.of(new CustomerDocument.BillingJson(
                            "4" + String.format("%015d", id % 1_000_000_000_000_000L),
                            "2028-01-01",
                            100 + i % 900)),
                    List.of(new CustomerDocument.PlacementJson(
                            // order komplett embedded (id + datum + betrag + store)
                            new CustomerDocument.OrderJson(
                                    id, // orderId = doc id, damit unique (order_placement.order_id ist unique)
                                    LocalDate.of(2021, 1, 1).plusDays(i % 1500).atStartOfDay(),
                                    BigDecimal.valueOf(5 + (i * 37) % 500).setScale(2, java.math.RoundingMode.HALF_UP),
                                    store),
                            LocalDate.of(2021, 1, 1).plusDays(i % 1500),
                            LocalDate.of(2021, 1, 15).plusDays(i % 1500),
                            i % 4 == 0 ? null : LocalDate.of(2021, 1, 10).plusDays(i % 1500)
                    ))));
        }
        return docs;
    }

    /** synthetischer store mit 10 films + 10 series embedded (wie seedStores) */
    private static CustomerDocument.StoreJson benchStore() {
        List<CustomerDocument.FilmJson> films = new ArrayList<>();
        List<CustomerDocument.SeriesJson> series = new ArrayList<>();
        for (int k = 0; k < 10; k++) {
            long fid = 1000L + k;
            films.add(new CustomerDocument.FilmJson(
                    fid, "Bench Film " + fid, 1990 + k, 90f + k,
                    List.of("German", "English"), List.of("Action", "Drama")));
            long sid = 2000L + k;
            series.add(new CustomerDocument.SeriesJson(
                    sid, "Bench Series " + sid, 1995 + k, 6 + k, 40f + k,
                    List.of("German"), List.of("Comedy", "Thriller")));
        }
        return new CustomerDocument.StoreJson(1L, "+43 1 55500001", films, series);
    }
}
