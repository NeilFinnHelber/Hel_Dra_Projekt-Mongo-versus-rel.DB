package at.spengergasse.sj2526pos1javaseed.presentation;

import at.spengergasse.sj2526pos1javaseed.benchmark.write.K6Launcher;
import at.spengergasse.sj2526pos1javaseed.benchmark.write.WriteOperations;
import at.spengergasse.sj2526pos1javaseed.benchmark.write.WriteRunStore;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.Map;

import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** http vertrag, den k6 (k6/write.js) und das frontend nutzen */
@WebMvcTest(value = WriteBenchmarkController.class,
        properties = "app.testdata.endpoint-enabled=true",
        excludeAutoConfiguration = {
                org.springframework.boot.autoconfigure.security.servlet.SecurityAutoConfiguration.class,
                org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration.class})
@Import(WriteRunStore.class)
class WriteBenchmarkControllerTest {

    private static final String STEP = "{\"operation\":\"update-all\",\"database\":\"mongo\",\"scale\":100}";

    @MockitoBean
    private WriteOperations operations;

    @MockitoBean
    private K6Launcher k6;

    @Autowired
    private MockMvc mockMvc;

    // ---------- schritte ----------

    @Test
    void prepare_execute_verify() throws Exception {
        when(operations.prepare(any())).thenReturn(Map.of("scale", 100, "filterCity", "Wien"));
        when(operations.execute(any())).thenReturn(100L);
        java.util.Map<String, Object> verified = new java.util.LinkedHashMap<>();
        verified.put("records", 100L);
        verified.put("storageBytes", 2048L);
        when(operations.verify(any())).thenReturn(verified);

        mockMvc.perform(post("/tests/write/prepare").contentType(MediaType.APPLICATION_JSON).content(STEP))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.filterCity").value("Wien"));
        mockMvc.perform(post("/tests/write/execute").contentType(MediaType.APPLICATION_JSON).content(STEP))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.affected").value(100));
        mockMvc.perform(post("/tests/write/verify").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"operation\":\"update-all\",\"database\":\"mongo\",\"scale\":100,\"affected\":100}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.records").value(100))
                .andExpect(jsonPath("$.storageBytes").value(2048));

        verify(operations).execute(argThat(s -> s.operation().equals("update-all") && s.database().equals("mongo")
                && s.scale() == 100 && s.seed() == 42L && s.chunkSize() == 1000));
        verify(operations).verify(argThat(s -> s.affected() == 100L));
    }

    @Test
    void invalid_step_is_400_and_nothing_runs() throws Exception {
        mockMvc.perform(post("/tests/write/prepare").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"operation\":\"insert\",\"database\":\"oracle\",\"scale\":100}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value(containsString("oracle")));
        verify(operations, never()).prepare(any());
    }

    @Test
    void failed_check_is_409_with_message() throws Exception {
        when(operations.execute(any())).thenThrow(new IllegalStateException("vor execute muss prepare laufen"));
        mockMvc.perform(post("/tests/write/execute").contentType(MediaType.APPLICATION_JSON).content(STEP))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value(containsString("prepare")));
    }

    @Test
    void ping_finish_and_environment() throws Exception {
        when(operations.describeEnvironment(any())).thenReturn(Map.of("postgresVersion", "17.6"));

        mockMvc.perform(get("/tests/write/ping")).andExpect(status().isNoContent());
        mockMvc.perform(get("/tests/write/environment").param("databases", "rel"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.postgresVersion").value("17.6"));
        verify(operations).describeEnvironment(argThat(c -> c.databases().equals(List.of("rel"))));

        mockMvc.perform(post("/tests/write/finish").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"databases\":[\"mongo\"]}"))
                .andExpect(status().isNoContent());
        verify(operations).finish(List.of("mongo"));
    }

    // ---------- k6 aus dem frontend ----------

    @Test
    void start_k6_with_normalized_config() throws Exception {
        when(k6.start(any())).thenReturn(Map.of("running", true));

        mockMvc.perform(post("/tests/write/k6").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"operations\":[\"insert\"],\"databases\":[\"REL\"],\"scales\":[100]}"))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.running").value(true));
        verify(k6).start(argThat(c -> c.databases().equals(List.of("rel")) && c.repetitions() == 5));
    }

    @Test
    void second_k6_start_is_409_and_invalid_config_is_400() throws Exception {
        when(k6.start(any())).thenThrow(new IllegalStateException("k6 läuft bereits"));
        mockMvc.perform(post("/tests/write/k6").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value(containsString("läuft bereits")));

        mockMvc.perform(post("/tests/write/k6").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"scales\":[5]}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void k6_status() throws Exception {
        when(k6.status()).thenReturn(Map.of("running", false, "exitCode", 0, "log", List.of("done")));
        mockMvc.perform(get("/tests/write/k6"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.exitCode").value(0))
                .andExpect(jsonPath("$.log[0]").value("done"));
    }

    // ---------- läufe ----------

    @Test
    void run_lifecycle_from_k6_to_frontend() throws Exception {
        String created = mockMvc.perform(post("/tests/write/runs").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"databases\":[\"rel\",\"mongo\"],\"scales\":[100],\"repetitions\":3}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").isNumber())
                .andExpect(jsonPath("$.status").value("RUNNING"))
                .andExpect(jsonPath("$.config.databases.length()").value(2))
                .andExpect(jsonPath("$.config.warmups").value(1))
                .andExpect(jsonPath("$.totalSteps").value(2 * 4))
                .andReturn().getResponse().getContentAsString();
        // die runs liegen im (zwischen tests geteilten) WriteRunStore, id also aus der antwort
        long id = com.jayway.jsonpath.JsonPath.<Number>read(created, "$.id").longValue();

        mockMvc.perform(put("/tests/write/runs/" + id).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"FINISHED\",\"completedSteps\":8,\"summaries\":[{\"meanMs\":1.5}],"
                                + "\"measurementsCsv\":\"id,database\\n1,rel\\n\",\"summaryCsv\":\"operation\\n\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("FINISHED"));

        mockMvc.perform(get("/tests/write"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(id))
                .andExpect(jsonPath("$[0].summaries[0].meanMs").value(1.5));
        mockMvc.perform(get("/tests/write/" + id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.completedSteps").value(8))
                .andExpect(jsonPath("$.measurementsCsv").doesNotExist());
        mockMvc.perform(get("/tests/write/" + id + "/measurements.csv"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith("text/csv"))
                .andExpect(content().string("id,database\n1,rel\n"));
        mockMvc.perform(get("/tests/write/" + id + "/summary.csv")).andExpect(status().isOk());
    }

    @Test
    void abort_marks_running_runs_and_restores_schema() throws Exception {
        mockMvc.perform(post("/tests/write/runs").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isCreated());

        mockMvc.perform(post("/tests/write/runs/abort"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.aborted").value(1));
        mockMvc.perform(get("/tests/write"))
                .andExpect(jsonPath("$[0].status").value("ABORTED"));
        verify(operations, org.mockito.Mockito.timeout(2000))
                .finish(argThat(dbs -> dbs.contains("mongo") && dbs.contains("mongo-schema")));
    }

    @Test
    void invalid_run_config_is_400() throws Exception {
        mockMvc.perform(post("/tests/write/runs").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"databases\":[\"oracle\"]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value(containsString("oracle")));
    }

    @Test
    void unknown_run_is_404() throws Exception {
        mockMvc.perform(get("/tests/write/99")).andExpect(status().isNotFound());
        mockMvc.perform(get("/tests/write/99/measurements.csv")).andExpect(status().isNotFound());
        mockMvc.perform(put("/tests/write/runs/99").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isNotFound());
    }

    // ---------- cloud ----------

    @Test
    void cloud_targets_without_configuration_are_400_and_nothing_starts() throws Exception {
        doThrow(new IllegalArgumentException("keine cloud-datenbank konfiguriert"))
                .when(operations).assertAvailable(argThat(c -> c != null && c.includesCloud()));

        mockMvc.perform(post("/tests/write/k6").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"databases\":[\"mongo-cloud\"]}"))
                .andExpect(status().isBadRequest())
                .andExpect(content().string(containsString("cloud")));
        mockMvc.perform(post("/tests/write/runs").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"databases\":[\"mongo-ref-cloud\"]}"))
                .andExpect(status().isBadRequest());
        verify(k6, never()).start(any());
    }

    @Test
    void cloud_availability() throws Exception {
        when(operations.cloudAvailable()).thenReturn(true);
        mockMvc.perform(get("/tests/write/cloud"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.available").value(true));
    }
}
