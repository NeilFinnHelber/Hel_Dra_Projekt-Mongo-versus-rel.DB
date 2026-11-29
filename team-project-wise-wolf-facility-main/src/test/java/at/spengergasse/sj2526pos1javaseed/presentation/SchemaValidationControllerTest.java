package at.spengergasse.sj2526pos1javaseed.presentation;

import at.spengergasse.sj2526pos1javaseed.nosql.CustomerSchemaCheck;
import at.spengergasse.sj2526pos1javaseed.nosql.MongoCustomerRepository;
import com.mongodb.MongoWriteException;
import com.mongodb.ServerAddress;
import com.mongodb.WriteError;
import org.bson.BsonDocument;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.hamcrest.Matchers.hasItem;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** /tests/schema (anzeigen + prüfen) und /items bei schema verletzung */
@WebMvcTest(value = {SchemaValidationController.class, BenchmarkItemController.class},
        excludeAutoConfiguration = {
                org.springframework.boot.autoconfigure.security.servlet.SecurityAutoConfiguration.class,
                org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration.class})
class SchemaValidationControllerTest {

    @MockitoBean
    private CustomerSchemaCheck check;

    @MockitoBean
    private MongoCustomerRepository mongoRepository;

    @Autowired
    private MockMvc mockMvc;

    @Test
    void get_returns_the_json_schema() throws Exception {
        mockMvc.perform(get("/tests/schema"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.bsonType").value("object"))
                .andExpect(jsonPath("$.required", hasItem("email")))
                .andExpect(jsonPath("$.properties.permission.enum", hasItem("Customer")));
    }

    @Test
    void post_runs_the_check() throws Exception {
        when(check.run()).thenReturn(new CustomerSchemaCheck.Result(true, true, List.of(
                new CustomerSchemaCheck.CaseResult("pflichtfeld-fehlt", "Pflichtfeld email fehlt", true, true, true, "abgelehnt"))));

        mockMvc.perform(post("/tests/schema"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.schemaActiveOnCustomers").value(true))
                .andExpect(jsonPath("$.cases[0].passed").value(true));
    }

    @Test
    void items_schema_violation_is_400() throws Exception {
        when(mongoRepository.insert(any())).thenThrow(new MongoWriteException(
                new WriteError(121, "Document failed validation", new BsonDocument()), new ServerAddress()));

        mockMvc.perform(post("/items").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"nickname\":\"x\",\"firstName\":\"A\",\"lastName\":\"B\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Dokument verletzt das JSON-Schema der Collection customers"));
    }
}
