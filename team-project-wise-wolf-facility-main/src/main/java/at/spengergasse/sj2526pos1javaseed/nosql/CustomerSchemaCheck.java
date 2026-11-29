package at.spengergasse.sj2526pos1javaseed.nosql;

import com.mongodb.MongoWriteException;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import org.bson.Document;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * prüft, ob mongodb das json-schema wirklich durchsetzt
 *
 * - legt eine temporäre collection mit demselben validator an (customers bleibt unberührt)
 * - fügt ein gültiges dokument ein (muss klappen) und mehrere absichtlich ungültige
 *   (müssen mit fehler 121 abgelehnt werden)
 * - wird vom frontend (POST /tests/schema) und vom junit test (CustomerSchemaCheckTest) genutzt
 */
@Service
public class CustomerSchemaCheck {

    static final String CHECK_COLLECTION = "schema_check";

    /** ein testfall: beschreibung, ob abgelehnt werden soll, und was am gültigen dokument verändert wird */
    private record Case(String name, String description, boolean expectRejected, Consumer<Document> change) {
    }

    /** ergebnis eines testfalls; passed = verhalten wie erwartet */
    public record CaseResult(String name, String description, boolean expectRejected, boolean rejected,
                             boolean passed, String message) {
    }

    public record Result(boolean schemaActiveOnCustomers, boolean allPassed, List<CaseResult> cases) {
    }

    private static final List<Case> CASES = List.of(
            new Case("gueltig", "Gültiges Dokument wird angenommen", false, d -> { }),
            new Case("pflichtfeld-fehlt", "Pflichtfeld email fehlt", true, d -> d.remove("email")),
            new Case("falscher-typ", "firstName ist eine Zahl statt Text", true, d -> d.put("firstName", 42)),
            new Case("ungueltige-rolle", "permission hat einen nicht erlaubten Wert", true,
                    d -> d.put("permission", "Superuser")),
            new Case("adresse-ohne-stadt", "Adresse ohne city", true,
                    d -> d.get("address", Document.class).remove("city")),
            new Case("falscher-typ-verschachtelt", "cvv in billingInformation ist Text statt Zahl", true,
                    d -> d.getList("billingInformation", Document.class).getFirst().put("cvv", "123")));

    private final MongoDatabase mongoDatabase;

    public CustomerSchemaCheck(MongoDatabase mongoDatabase) {
        this.mongoDatabase = mongoDatabase;
    }

    public Result run() {
        CustomerSchema.recreate(mongoDatabase, CHECK_COLLECTION, true);
        MongoCollection<Document> collection = mongoDatabase.getCollection(CHECK_COLLECTION);
        List<CaseResult> results = new ArrayList<>();
        try {
            long id = 1;
            for (Case c : CASES) {
                Document doc = validDocument(id++);
                c.change().accept(doc);
                boolean rejected;
                String message;
                try {
                    collection.insertOne(doc);
                    rejected = false;
                    message = "angenommen";
                } catch (MongoWriteException e) {
                    rejected = e.getCode() == CustomerSchema.VALIDATION_ERROR_CODE;
                    message = rejected ? "abgelehnt (Fehler 121: Document failed validation)" : e.getMessage();
                }
                results.add(new CaseResult(c.name(), c.description(), c.expectRejected(), rejected,
                        rejected == c.expectRejected(), message));
            }
        } finally {
            collection.drop();
        }
        boolean active = CustomerSchema.isActive(mongoDatabase, MongoCustomerRepository.COLLECTION_NAME);
        return new Result(active, results.stream().allMatch(CaseResult::passed), results);
    }

    /** gültiges kundendokument wie es MongoCustomerRepository schreibt */
    static Document validDocument(long id) {
        return Document.parse("""
                {
                  "nickname": "schema.test%d",
                  "email": "schema.test%d@example.com",
                  "firstName": "Schema",
                  "lastName": "Test",
                  "permission": "Customer",
                  "address": { "street": "Teststraße 1", "city": "Wien", "zipCode": "1010", "country": "Austria" },
                  "billingInformation": [ { "cardNumber": "4000000000000002", "expirationDate": "2030-01-01", "cvv": 123 } ],
                  "orderPlacements": [
                    { "order": { "orderId": %d, "orderDate": "2025-01-01T10:00:00", "totalAmount": 12.5, "store": { "storeId": 1 } },
                      "orderDate": "2025-01-01", "orderReturnDate": "2025-01-05", "actualReturnDate": null }
                  ]
                }
                """.formatted(id, id, 1_000_000L + id)).append("_id", id);
    }
}
