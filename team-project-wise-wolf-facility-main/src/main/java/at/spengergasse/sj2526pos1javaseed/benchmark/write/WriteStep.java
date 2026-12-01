package at.spengergasse.sj2526pos1javaseed.benchmark.write;

import at.spengergasse.sj2526pos1javaseed.testdata.TestDataSizes;

import java.util.Locale;

/**
 * ein einzelner schritt des write benchmarks = request body von
 * POST /tests/write/prepare, /execute und /verify
 *
 * k6 schickt für prepare, execute und verify denselben schritt, die app
 * holt sich dazu den vorbereiteten datensatz (WriteOperations)
 *
 * @param operation insert, update-filter, update-all, delete-filter
 * @param database  rel, mongo, mongo-schema, mongo-ref
 * @param scale     anzahl kunden im datensatz (10 - 100.000)
 * @param seed      seed vom testdaten generator, default 42
 * @param chunkSize kunden pro chunk = pro jdbc batch / insertMany, default 1000
 * @param affected  nur bei /verify: von /execute gemeldete betroffene datensätze
 */
public record WriteStep(String operation, String database, Integer scale, Long seed, Integer chunkSize,
                        Long affected) {

    public WriteStep {
        operation = check(operation, BenchmarkConfig.SUPPORTED_OPERATIONS, "operation");
        database = check(database, BenchmarkConfig.SUPPORTED_DATABASES, "datenbank");
        if (scale == null || scale < TestDataSizes.MIN_CUSTOMERS || scale > TestDataSizes.MAX_CUSTOMERS) {
            throw new IllegalArgumentException("skalierung muss zwischen " + TestDataSizes.MIN_CUSTOMERS
                    + " und " + TestDataSizes.MAX_CUSTOMERS + " liegen, war " + scale);
        }
        seed = seed == null ? 42L : seed;
        chunkSize = chunkSize == null ? 1000 : chunkSize;
        if (chunkSize < 1 || chunkSize > 10_000) {
            throw new IllegalArgumentException("chunkSize muss zwischen 1 und 10000 liegen, war " + chunkSize);
        }
    }

    public WriteStep(String operation, String database, int scale) {
        this(operation, database, scale, null, null, null);
    }

    private static String check(String value, java.util.List<String> allowed, String what) {
        String v = value == null ? "" : value.strip().toLowerCase(Locale.ROOT);
        if (!allowed.contains(v)) {
            throw new IllegalArgumentException("unbekannte " + what + " '" + value + "', erlaubt: " + allowed);
        }
        return v;
    }

    public boolean relational() {
        return "rel".equals(database);
    }
}
