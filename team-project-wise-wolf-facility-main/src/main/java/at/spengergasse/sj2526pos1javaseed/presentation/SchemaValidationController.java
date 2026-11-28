package at.spengergasse.sj2526pos1javaseed.presentation;

import at.spengergasse.sj2526pos1javaseed.nosql.CustomerSchema;
import at.spengergasse.sj2526pos1javaseed.nosql.CustomerSchemaCheck;
import org.bson.Document;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * GET  /tests/schema: das json-schema ($jsonSchema) der customers collection
 * POST /tests/schema: prüft, ob mongodb das json-schema durchsetzt (gültiges dokument angenommen,
 * absichtlich ungültige abgelehnt). arbeitet auf einer temporären collection, customers bleibt unberührt.
 */
@RestController
@RequestMapping("/tests/schema")
public class SchemaValidationController {

    private final CustomerSchemaCheck check;

    public SchemaValidationController(CustomerSchemaCheck check) {
        this.check = check;
    }

    @GetMapping
    public Document schema() {
        return CustomerSchema.jsonSchema();
    }

    @PostMapping
    public CustomerSchemaCheck.Result run() {
        return check.run();
    }
}
