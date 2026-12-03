package com.tenderhaat.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tenderhaat.auth.SecurityRoles;
import com.tenderhaat.domain.model.OrgType;
import com.tenderhaat.domain.model.Organization;
import com.tenderhaat.domain.model.User;
import com.tenderhaat.domain.repository.OrganizationRepository;
import com.tenderhaat.domain.repository.RevokedTokenRepository;
import com.tenderhaat.domain.repository.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = {
    "app.jwt.secret=integration-test-hmac-secret-minimum-32-chars-2026",
    "app.jwt.expiry-minutes=60",
    "app.bootstrap.admin.email=bootstrap.admin@tenderhaat.test",
    "app.bootstrap.admin.password=BootstrapAdmin#2026"
})
class AuthIntegrationIT {

    private static final String BOOTSTRAP_ADMIN_EMAIL = "bootstrap.admin@tenderhaat.test";
    private static final String BOOTSTRAP_ADMIN_PASSWORD = "BootstrapAdmin#2026";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private OrganizationRepository organizationRepository;

    @Autowired
    private RevokedTokenRepository revokedTokenRepository;

    @BeforeEach
    @AfterEach
    void cleanDatabaseState() {
        revokedTokenRepository.deleteAllInBatch();
        userRepository.findAll().stream()
            .filter(user -> !BOOTSTRAP_ADMIN_EMAIL.equalsIgnoreCase(user.getEmail()))
            .forEach(userRepository::delete);
        userRepository.flush();
        organizationRepository.deleteAllInBatch();
    }

    @Test
    void registersBuyerWithDedicatedOrgLogsInAndAuthenticatesMe() throws Exception {
        String registerBody = """
            {
              "fullName": "Jane Buyer",
              "email": "Jane.Buyer@Acme.Test",
              "password": "BuyerPassword#2026",
              "role": "BUYER",
              "companyName": "Acme Procurement Authority"
            }
            """;

        mockMvc.perform(post("/api/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content(registerBody))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.email").value("jane.buyer@acme.test"))
            .andExpect(jsonPath("$.role").value("BUYER"))
            .andExpect(jsonPath("$.companyName").value("Acme Procurement Authority"));

        User persistedUser = userRepository.findWithRolesAndOrganizationByEmailIgnoreCase("jane.buyer@acme.test")
            .orElseThrow();
        Organization persistedOrg = persistedUser.getOrganization();
        assertNotNull(persistedOrg);
        assertEquals(OrgType.BUYER, persistedOrg.getOrgType());
        assertEquals("Acme Procurement Authority", persistedOrg.getName());

        String loginBody = """
            {
              "email": "jane.buyer@acme.test",
              "password": "BuyerPassword#2026"
            }
            """;

        MvcResult loginResult = mockMvc.perform(post("/api/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content(loginBody))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.tokenType").value("Bearer"))
            .andExpect(jsonPath("$.user.role").value("BUYER"))
            .andExpect(jsonPath("$.user.companyName").value("Acme Procurement Authority"))
            .andReturn();

        JsonNode loginJson = objectMapper.readTree(loginResult.getResponse().getContentAsString());
        String token = loginJson.get("token").asText();

        mockMvc.perform(get("/api/auth/me")
                .header("Authorization", "Bearer " + token))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.email").value("jane.buyer@acme.test"))
            .andExpect(jsonPath("$.role").value("BUYER"))
            .andExpect(jsonPath("$.authorities[0]").value("ROLE_BUYER"))
            .andExpect(jsonPath("$.authenticated").value(true));
    }

    @Test
    void registersSellerWithSupplierOrganizationAndRejectsMissingOrganizationName() throws Exception {
        String missingCompany = """
            {
              "fullName": "Buyer Without Org",
              "email": "noorg@acme.test",
              "password": "BuyerPassword#2026",
              "role": "BUYER",
              "companyName": null
            }
            """;

        mockMvc.perform(post("/api/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content(missingCompany))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.status").value(400));

        String sellerBody = """
            {
              "fullName": "Sam Supplier",
              "email": "sam@delta.test",
              "password": "SellerPassword#2026",
              "role": "SELLER",
              "companyName": "Delta Builders Ltd"
            }
            """;

        mockMvc.perform(post("/api/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content(sellerBody))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.role").value("SELLER"))
            .andExpect(jsonPath("$.companyName").value("Delta Builders Ltd"));

        User seller = userRepository.findWithRolesAndOrganizationByEmailIgnoreCase("sam@delta.test").orElseThrow();
        assertEquals(OrgType.SUPPLIER, seller.getOrganization().getOrgType());
    }

    @Test
    void rejectsDuplicateEmailExistingOrganizationAndPublicAdminRegistration() throws Exception {
        String firstBuyer = """
            {
              "fullName": "First Buyer",
              "email": "dup@acme.test",
              "password": "BuyerPassword#2026",
              "role": "BUYER",
              "companyName": "Metro Works Authority"
            }
            """;
        mockMvc.perform(post("/api/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content(firstBuyer))
            .andExpect(status().isCreated());

        String duplicateEmail = """
            {
              "fullName": "Second User",
              "email": "DUP@ACME.TEST",
              "password": "BuyerPassword#2026",
              "role": "SELLER",
              "companyName": "Other Supplier Ltd"
            }
            """;
        mockMvc.perform(post("/api/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content(duplicateEmail))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.status").value(409));

        String joinExistingOrgAttempt = """
            {
              "fullName": "Unauthorized Joiner",
              "email": "intruder@acme.test",
              "password": "BuyerPassword#2026",
              "role": "BUYER",
              "companyName": "metro works authority"
            }
            """;
        mockMvc.perform(post("/api/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content(joinExistingOrgAttempt))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.status").value(409));

        String adminAttempt = """
            {
              "fullName": "Public Admin",
              "email": "public.admin@acme.test",
              "password": "AdminPassword#2026",
              "role": "ADMIN",
              "companyName": "TenderHaat"
            }
            """;
        mockMvc.perform(post("/api/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content(adminAttempt))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.status").value(403))
            .andExpect(jsonPath("$.message").value("Administrator self-registration is disabled"));
    }

    @Test
    void rejectsInvalidCredentialsAndDisabledAccounts() throws Exception {
        String registerBody = """
            {
              "fullName": "Disabled Candidate",
              "email": "disabled.user@acme.test",
              "password": "BuyerPassword#2026",
              "role": "BUYER",
              "companyName": "North Grid Corp"
            }
            """;
        mockMvc.perform(post("/api/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content(registerBody))
            .andExpect(status().isCreated());

        mockMvc.perform(post("/api/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"email": "disabled.user@acme.test", "password": "WrongPassword#2026"}
                    """))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.status").value(401));

        MvcResult validLogin = mockMvc.perform(post("/api/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"email": "disabled.user@acme.test", "password": "BuyerPassword#2026"}
                    """))
            .andExpect(status().isOk())
            .andReturn();
        String activeToken = objectMapper.readTree(validLogin.getResponse().getContentAsString()).get("token").asText();

        User user = userRepository.findByEmailIgnoreCase("disabled.user@acme.test").orElseThrow();
        user.setActive(false);
        userRepository.saveAndFlush(user);

        mockMvc.perform(post("/api/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"email": "disabled.user@acme.test", "password": "BuyerPassword#2026"}
                    """))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.status").value(403))
            .andExpect(jsonPath("$.message").value("Account is disabled"));

        mockMvc.perform(get("/api/auth/me")
                .header("Authorization", "Bearer " + activeToken))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.status").value(401));
    }

    @Test
    void logoutPersistsRevokedTokenInPostgresAndRejectsReuse() throws Exception {
        String registerBody = """
            {
              "fullName": "Logout Tester",
              "email": "logout@delta.test",
              "password": "SellerPassword#2026",
              "role": "SELLER",
              "companyName": "Omega Engineering Ltd"
            }
            """;
        mockMvc.perform(post("/api/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content(registerBody))
            .andExpect(status().isCreated());

        MvcResult loginResult = mockMvc.perform(post("/api/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"email": "logout@delta.test", "password": "SellerPassword#2026"}
                    """))
            .andExpect(status().isOk())
            .andReturn();

        String token = objectMapper.readTree(loginResult.getResponse().getContentAsString()).get("token").asText();

        mockMvc.perform(get("/api/auth/me")
                .header("Authorization", "Bearer " + token))
            .andExpect(status().isOk());

        mockMvc.perform(post("/api/auth/logout")
                .header("Authorization", "Bearer " + token))
            .andExpect(status().isNoContent());

        assertEquals(1L, revokedTokenRepository.count());

        mockMvc.perform(get("/api/auth/me")
                .header("Authorization", "Bearer " + token))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.status").value(401))
            .andExpect(jsonPath("$.message").value("Invalid, expired, or revoked bearer token"));
    }

    @Test
    void bootstrappedAdminCanSignInAndVerifyMe() throws Exception {
        User admin = userRepository.findWithRolesAndOrganizationByEmailIgnoreCase(BOOTSTRAP_ADMIN_EMAIL)
            .orElseThrow();
        assertTrue(admin.getRoles().stream().anyMatch(r -> SecurityRoles.ADMIN.equals(r.getName())));

        String loginBody = """
            {
              "email": "%s",
              "password": "%s"
            }
            """.formatted(BOOTSTRAP_ADMIN_EMAIL, BOOTSTRAP_ADMIN_PASSWORD);

        MvcResult loginResult = mockMvc.perform(post("/api/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content(loginBody))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.user.role").value("ADMIN"))
            .andReturn();

        String token = objectMapper.readTree(loginResult.getResponse().getContentAsString()).get("token").asText();

        mockMvc.perform(get("/api/auth/me")
                .header("Authorization", "Bearer " + token))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.email").value(BOOTSTRAP_ADMIN_EMAIL))
            .andExpect(jsonPath("$.role").value("ADMIN"))
            .andExpect(jsonPath("$.authorities[0]").value("ROLE_ADMIN"));
    }
}
