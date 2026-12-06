package com.tenderhaat.integration.fixture;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/**
 * Shared base class for PostgreSQL-backed controller integration tests.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = {
    "app.jwt.secret=integration-test-hmac-secret-minimum-32-chars-2026",
    "app.jwt.expiry-minutes=60",
    "app.bootstrap.admin.email=bootstrap.admin@tenderhaat.test",
    "app.bootstrap.admin.password=BootstrapAdmin#2026"
})
public abstract class AbstractControllerIntegrationTest {

    @Autowired
    protected MockMvc mockMvc;

    @Autowired
    protected ObjectMapper objectMapper;

    @Autowired
    protected IntegrationTestFixtures fixtures;

    @BeforeEach
    @AfterEach
    void resetIntegrationDatabase() {
        fixtures.resetDatabase();
    }

    protected ResultActions performGet(String path, String bearerToken) throws Exception {
        return mockMvc.perform(withOptionalBearer(get(path), bearerToken));
    }

    protected ResultActions performPost(String path, Object body, String bearerToken) throws Exception {
        MockHttpServletRequestBuilder request = withOptionalBearer(post(path), bearerToken);
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(body));
        }
        return mockMvc.perform(request);
    }

    protected ResultActions performPut(String path, Object body, String bearerToken) throws Exception {
        MockHttpServletRequestBuilder request = withOptionalBearer(put(path), bearerToken)
            .contentType(MediaType.APPLICATION_JSON)
            .content(objectMapper.writeValueAsString(body));
        return mockMvc.perform(request);
    }

    protected ResultActions performDelete(String path, String bearerToken) throws Exception {
        return mockMvc.perform(withOptionalBearer(delete(path), bearerToken));
    }

    protected JsonNode readJson(MvcResult result) throws Exception {
        return objectMapper.readTree(result.getResponse().getContentAsString());
    }

    private MockHttpServletRequestBuilder withOptionalBearer(MockHttpServletRequestBuilder builder, String token) {
        if (token != null && !token.isBlank()) {
            builder.header("Authorization", "Bearer " + token);
        }
        return builder;
    }
}
