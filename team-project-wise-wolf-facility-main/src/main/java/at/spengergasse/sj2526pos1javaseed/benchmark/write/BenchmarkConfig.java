package at.spengergasse.sj2526pos1javaseed.benchmark.write;

import at.spengergasse.sj2526pos1javaseed.testdata.TestDataSizes;

import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * konfiguration eines write benchmark laufs = request body von POST /tests/write/runs
 *
 * k6 meldet damit einen lauf an (WriteRunStore), die app normalisiert + validiert die werte,
 * k6 übernimmt die normalisierte config für seine schleifen. ungültig -> 400, k6 bricht ab,
 * bevor eine db angefasst wird
 *
 * - alle felder optional, null -> default (insert, 3 dbs, 100/1000/100000,
 *   1 warmup + 5 wiederholungen)
 * - wird im konstruktor validiert, ungültige werte -> IllegalArgumentException
 *   (bevor irgendeine db angefasst wird)
 *
 * @param operations  teilmenge von insert, insert-one, update-filter, update-all, delete-filter
 * @param databases   teilmenge von rel, mongo, mongo-schema, mongo-ref (einzeln wählbar);
 *                    mongo-schema = mongo embedded mit aktivem json-schema validator;
 *                    mongo-cloud / mongo-ref-cloud = gleiche modelle auf der cloud datenbank (CloudMongo)
 * @param scales      anzahl kunden pro datensatz, je 10 - 100.000
 * @param repetitions gemessene wiederholungen pro kombination (fließen in die statistik)
 * @param warmups     aufwärmläufe pro kombination, werden exportiert aber nicht ausgewertet
 * @param seed        seed vom testdaten generator
 * @param chunkSize   kunden pro chunk = pro jdbc batch / insertMany
 */
public record BenchmarkConfig(List<String> operations, List<String> databases, List<Integer> scales,
                              Integer repetitions, Integer warmups, Long seed, Integer chunkSize) {

    public static final List<String> SUPPORTED_OPERATIONS =
            List.of("insert", "insert-one", "update-filter", "update-all", "delete-filter");
    public static final List<String> SUPPORTED_DATABASES = List.of("rel", "mongo", "mongo-schema", "mongo-ref", "mongo-cloud", "mongo-ref-cloud");
    public static final List<String> DEFAULT_DATABASES = List.of("rel", "mongo", "mongo-ref");
    public static final List<Integer> DEFAULT_SCALES = List.of(100, 1000, 100_000);

    public BenchmarkConfig {
        operations = normalize(operations, List.of("insert"), SUPPORTED_OPERATIONS, "operation");
        databases = normalize(databases, DEFAULT_DATABASES, SUPPORTED_DATABASES, "datenbank");
        scales = scales == null || scales.isEmpty() ? DEFAULT_SCALES
                : scales.stream().filter(Objects::nonNull).distinct().toList();
        for (int s : scales) {
            if (s < TestDataSizes.MIN_CUSTOMERS || s > TestDataSizes.MAX_CUSTOMERS) {
                throw new IllegalArgumentException("skalierung muss zwischen " + TestDataSizes.MIN_CUSTOMERS
                        + " und " + TestDataSizes.MAX_CUSTOMERS + " liegen, war " + s);
            }
        }
        repetitions = repetitions == null ? 5 : repetitions;
        if (repetitions < 1 || repetitions > 100) {
            throw new IllegalArgumentException("repetitions muss zwischen 1 und 100 liegen, war " + repetitions);
        }
        warmups = warmups == null ? 1 : warmups;
        if (warmups < 0 || warmups > 10) {
            throw new IllegalArgumentException("warmups muss zwischen 0 und 10 liegen, war " + warmups);
        }
        seed = seed == null ? 42L : seed;
        chunkSize = chunkSize == null ? 1000 : chunkSize;
        if (chunkSize < 1 || chunkSize > 10_000) {
            throw new IllegalArgumentException("chunkSize muss zwischen 1 und 10000 liegen, war " + chunkSize);
        }
    }

    /** null/leer -> default, sonst kleinschreiben, doppelte raus, gegen erlaubte werte prüfen (reihenfolge wie erlaubt) */
    private static List<String> normalize(List<String> values, List<String> defaults, List<String> allowed, String what) {
        if (values == null || values.isEmpty()) {
            return defaults;
        }
        List<String> cleaned = values.stream()
                .filter(Objects::nonNull)
                .map(v -> v.strip().toLowerCase(Locale.ROOT))
                .filter(v -> !v.isEmpty())
                .distinct()
                .toList();
        for (String v : cleaned) {
            if (!allowed.contains(v)) {
                throw new IllegalArgumentException("unbekannte " + what + " '" + v + "', erlaubt: " + allowed);
            }
        }
        if (cleaned.isEmpty()) {
            throw new IllegalArgumentException("mindestens eine " + what + " angeben: " + allowed);
        }
        return allowed.stream().filter(cleaned::contains).toList();
    }

    /** alle defaults */
    public static BenchmarkConfig defaults() {
        return new BenchmarkConfig(null, null, null, null, null, null, null);
    }

    public boolean includesRelational() {
        return databases.contains("rel");
    }

    /** anzahl messungen = skalierungen x operationen x dbs x (warmups + wiederholungen) */
    public int totalSteps() {
        return scales.size() * operations.size() * databases.size() * (warmups + repetitions);
    }

    /** mindestens ein ziel auf der cloud datenbank (mongo-cloud, mongo-ref-cloud) */
    public boolean includesCloud() {
        return databases.stream().anyMatch(d -> d.endsWith("-cloud"));
    }

    /** mongo, mongo-schema und mongo-ref liegen auf demselben (lokalen) mongo server */
    public boolean includesMongo() {
        return databases.contains("mongo") || databases.contains("mongo-schema") || databases.contains("mongo-ref");
    }
}
