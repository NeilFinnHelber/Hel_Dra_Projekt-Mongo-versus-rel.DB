package at.spengergasse.sj2526pos1javaseed.nosql;

import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.CreateCollectionOptions;
import com.mongodb.client.model.ValidationAction;
import com.mongodb.client.model.ValidationLevel;
import com.mongodb.client.model.ValidationOptions;
import org.bson.Document;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;

/**
 * json-schema ($jsonSchema validator) für die customers collection (embedded modell)
 *
 * - schema steht in src/main/resources/nosql/customers.schema.json
 * - strict + error: jeder insert/update wird geprüft, ungültige dokumente lehnt mongodb
 *   mit fehler 121 (DocumentValidationFailure) ab
 * - aktiv per default (app.mongodb.schema-validation, MongoSchemaInitializer)
 */
public final class CustomerSchema {

    public static final String RESOURCE = "nosql/customers.schema.json";

    /** fehlercode von mongodb, wenn ein dokument das schema verletzt */
    public static final int VALIDATION_ERROR_CODE = 121;

    private static final Document JSON_SCHEMA = load();

    private CustomerSchema() {
    }

    /** das $jsonSchema dokument (kopie) */
    public static Document jsonSchema() {
        return Document.parse(JSON_SCHEMA.toJson());
    }

    public static Document validator() {
        return new Document("$jsonSchema", jsonSchema());
    }

    /** collection droppen und leer neu anlegen, mit oder ohne validator */
    public static void recreate(MongoDatabase db, String collection, boolean withSchema) {
        db.getCollection(collection).drop();
        if (withSchema) {
            db.createCollection(collection, new CreateCollectionOptions().validationOptions(validationOptions()));
        } else {
            db.createCollection(collection);
        }
    }

    /** validator auf die collection setzen, daten bleiben erhalten; fehlt die collection, wird sie angelegt */
    public static void apply(MongoDatabase db, String collection) {
        if (exists(db, collection)) {
            db.runCommand(new Document("collMod", collection)
                    .append("validator", validator())
                    .append("validationLevel", "strict")
                    .append("validationAction", "error"));
        } else {
            db.createCollection(collection, new CreateCollectionOptions().validationOptions(validationOptions()));
        }
    }

    /** hat die collection einen $jsonSchema validator? */
    public static boolean isActive(MongoDatabase db, String collection) {
        Document info = db.listCollections().filter(new Document("name", collection)).first();
        if (info == null) {
            return false;
        }
        Document options = info.get("options", Document.class);
        Document validator = options != null ? options.get("validator", Document.class) : null;
        return validator != null && validator.containsKey("$jsonSchema");
    }

    private static boolean exists(MongoDatabase db, String collection) {
        return db.listCollectionNames().into(new java.util.ArrayList<>()).contains(collection);
    }

    private static ValidationOptions validationOptions() {
        return new ValidationOptions()
                .validator(validator())
                .validationLevel(ValidationLevel.STRICT)
                .validationAction(ValidationAction.ERROR);
    }

    private static Document load() {
        try (InputStream in = CustomerSchema.class.getClassLoader().getResourceAsStream(RESOURCE)) {
            if (in == null) {
                throw new IllegalStateException("schema datei fehlt: " + RESOURCE);
            }
            return Document.parse(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
