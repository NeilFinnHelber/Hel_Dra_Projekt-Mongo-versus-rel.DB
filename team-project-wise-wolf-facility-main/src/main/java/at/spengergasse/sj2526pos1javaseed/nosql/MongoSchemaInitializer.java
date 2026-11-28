package at.spengergasse.sj2526pos1javaseed.nosql;

import com.mongodb.client.MongoDatabase;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * aktiviert beim start das json-schema auf der customers collection
 * (app.mongodb.schema-validation=true, default). bestehende daten bleiben, ab dann wird jeder
 * insert/update gegen das schema geprüft. ist mongodb nicht erreichbar, startet die app trotzdem.
 */
@Slf4j
@Component
@Order(0)
@ConditionalOnProperty(name = "app.mongodb.schema-validation", havingValue = "true", matchIfMissing = true)
public class MongoSchemaInitializer implements ApplicationRunner {

    private final MongoDatabase mongoDatabase;

    public MongoSchemaInitializer(MongoDatabase mongoDatabase) {
        this.mongoDatabase = mongoDatabase;
    }

    @Override
    public void run(ApplicationArguments args) {
        try {
            CustomerSchema.apply(mongoDatabase, MongoCustomerRepository.COLLECTION_NAME);
            log.info("JSON-Schema auf {} aktiv", MongoCustomerRepository.COLLECTION_NAME);
        } catch (Exception e) {
            log.warn("JSON-Schema konnte nicht aktiviert werden: {}", e.getMessage());
        }
    }
}
