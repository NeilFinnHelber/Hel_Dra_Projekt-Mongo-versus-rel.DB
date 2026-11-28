package at.spengergasse.sj2526pos1javaseed.nosql;

import at.spengergasse.sj2526pos1javaseed.benchmark.write.BenchmarkDataset;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.mongodb.MongoWriteException;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.mongodb.client.MongoDatabase;
import org.bson.Document;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.MongoDBContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * json-schema gegen eine echte mongodb (testcontainers, docker nötig):
 * verletzungen werden abgelehnt (grün = abgelehnt), echte dokumente der app gehen durch
 */
@Testcontainers
class CustomerSchemaTest {

    @Container
    static final MongoDBContainer MONGO = new MongoDBContainer("mongo:7");

    static MongoClient client;
    static MongoDatabase db;

    /** wie das objectmapper bean von spring boot (datumswerte als iso strings) */
    static final ObjectMapper MAPPER = JsonMapper.builder().findAndAddModules()
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS).build();

    @BeforeAll
    static void connect() {
        client = MongoClients.create(MONGO.getConnectionString());
        db = client.getDatabase("schema_test");
    }

    @AfterAll
    static void close() {
        client.close();
    }

    @Test
    void check_rejects_every_violation_and_accepts_valid_document() {
        CustomerSchemaCheck.Result result = new CustomerSchemaCheck(db).run();

        assertThat(result.allPassed()).isTrue();
        assertThat(result.cases()).filteredOn(CustomerSchemaCheck.CaseResult::expectRejected)
                .hasSizeGreaterThanOrEqualTo(3)
                .allMatch(CustomerSchemaCheck.CaseResult::rejected);
        assertThat(result.cases()).filteredOn(c -> !c.expectRejected())
                .singleElement().matches(c -> !c.rejected());
        // temporäre collection ist wieder weg
        assertThat(db.listCollectionNames().into(new java.util.ArrayList<>())).doesNotContain("schema_check");
    }

    @Test
    void missing_required_field_is_rejected_with_code_121() {
        CustomerSchema.recreate(db, "customers_missing", true);
        Document doc = CustomerSchemaCheck.validDocument(1);
        doc.remove("nickname");

        assertThatThrownBy(() -> db.getCollection("customers_missing").insertOne(doc))
                .isInstanceOf(MongoWriteException.class)
                .satisfies(e -> assertThat(((MongoWriteException) e).getCode()).isEqualTo(CustomerSchema.VALIDATION_ERROR_CODE));
    }

    @Test
    void wrong_type_and_invalid_enum_are_rejected_update_too() {
        CustomerSchema.recreate(db, "customers_update", true);
        db.getCollection("customers_update").insertOne(CustomerSchemaCheck.validDocument(1));

        // auch updates werden geprüft (validationLevel strict)
        assertThatThrownBy(() -> db.getCollection("customers_update")
                .updateOne(new Document("_id", 1L), new Document("$set", new Document("permission", "Root"))))
                .isInstanceOf(MongoWriteException.class);
        assertThatThrownBy(() -> db.getCollection("customers_update")
                .updateOne(new Document("_id", 1L), new Document("$set", new Document("lastName", 7))))
                .isInstanceOf(MongoWriteException.class);
    }

    @Test
    void generated_documents_satisfy_the_schema() {
        CustomerSchema.recreate(db, MongoCustomerRepository.COLLECTION_NAME, true);
        MongoCustomerRepository repo = new MongoCustomerRepository(db, MAPPER);
        BenchmarkDataset ds = BenchmarkDataset.generate(42, 300, 1000);

        repo.insertBatch(ds.documents(), 100);

        assertThat(db.getCollection(MongoCustomerRepository.COLLECTION_NAME).countDocuments()).isEqualTo(300);
        // update ohne filter (wie im benchmark) bleibt gültig
        assertThat(repo.updateLastNameAll("Geaendert")).isEqualTo(300);
    }

    @Test
    void apply_activates_schema_on_existing_collection_and_keeps_data() {
        CustomerSchema.recreate(db, "customers_apply", false);
        db.getCollection("customers_apply").insertOne(CustomerSchemaCheck.validDocument(1));
        assertThat(CustomerSchema.isActive(db, "customers_apply")).isFalse();

        CustomerSchema.apply(db, "customers_apply");

        assertThat(CustomerSchema.isActive(db, "customers_apply")).isTrue();
        assertThat(db.getCollection("customers_apply").countDocuments()).isEqualTo(1);
        Document invalid = CustomerSchemaCheck.validDocument(2);
        invalid.put("email", "keine-mail");
        assertThatThrownBy(() -> db.getCollection("customers_apply").insertOne(invalid))
                .isInstanceOf(MongoWriteException.class);
    }
}
