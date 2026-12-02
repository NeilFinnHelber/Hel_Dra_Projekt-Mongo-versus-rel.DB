package at.spengergasse.sj2526pos1javaseed.nosql;

import at.spengergasse.sj2526pos1javaseed.nosql.ref.MongoReferencedRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mongodb.ConnectionString;
import com.mongodb.MongoClientSettings;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.mongodb.client.MongoDatabase;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * zweite mongodb in der cloud (z.b. mongodb atlas free tier), nur für die benchmarks
 *
 * - connection string kommt aus der umgebung (app.mongodb.cloud.uri, in docker-compose aus
 *   der ignorierten datei atlas-credentials.env -> MONGODB_URI), nie aus dem repo
 * - leer = keine cloud, die benchmark ziele *-cloud sind dann nicht verfügbar
 * - client wird erst beim ersten zugriff aufgebaut: app start hängt nicht am internet
 * - gleiche repositories wie lokal, nur auf der cloud datenbank -> gleicher code, gleiche tests
 */
@Component
public class CloudMongo {

    private final String uri;
    private final String databaseName;
    private final ObjectMapper objectMapper;

    private MongoClient client;
    private MongoDatabase database;
    private MongoCustomerRepository customerRepository;
    private MongoReferencedRepository referencedRepository;

    public CloudMongo(@Value("${app.mongodb.cloud.uri:}") String uri,
                      @Value("${app.mongodb.cloud.database:videothek}") String databaseName,
                      ObjectMapper objectMapper) {
        this.uri = uri == null ? "" : uri.strip();
        this.databaseName = databaseName;
        this.objectMapper = objectMapper;
    }

    /** cloud konfiguriert? */
    public boolean available() {
        return !uri.isEmpty();
    }

    /** wirft IllegalArgumentException (-> 400), wenn ein *-cloud ziel ohne konfiguration gewählt wird */
    public void requireAvailable() {
        if (!available()) {
            throw new IllegalArgumentException("keine cloud-datenbank konfiguriert "
                    + "(MONGODB_URI in atlas-credentials.env bzw. app.mongodb.cloud.uri)");
        }
    }

    public synchronized MongoClient client() {
        requireAvailable();
        if (client == null) {
            client = MongoClients.create(MongoClientSettings.builder()
                    .applyConnectionString(new ConnectionString(uri))
                    .build());
        }
        return client;
    }

    public synchronized MongoDatabase database() {
        if (database == null) {
            database = client().getDatabase(databaseName);
        }
        return database;
    }

    public synchronized MongoCustomerRepository customerRepository() {
        if (customerRepository == null) {
            customerRepository = new MongoCustomerRepository(database(), objectMapper);
        }
        return customerRepository;
    }

    public synchronized MongoReferencedRepository referencedRepository() {
        if (referencedRepository == null) {
            referencedRepository = new MongoReferencedRepository(database());
        }
        return referencedRepository;
    }

    /** ziel name ohne cloud suffix: mongo-cloud -> mongo, mongo-ref-cloud -> mongo-ref */
    public static String base(String database) {
        return isCloud(database) ? database.substring(0, database.length() - "-cloud".length()) : database;
    }

    public static boolean isCloud(String database) {
        return database != null && database.endsWith("-cloud");
    }

    @PreDestroy
    synchronized void close() {
        if (client != null) {
            client.close();
        }
    }
}
