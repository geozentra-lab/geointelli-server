package com.geointelli.ai.property.service.controller;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import com.geointelli.ai.property.service.entity.LenderLoanType;

import com.geointelli.ai.property.service.service.LenderCollateralAnalysisService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.server.ResponseStatusException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.geointelli.ai.property.service.advice.GlobalExceptionHandler;
import com.geointelli.ai.property.service.advice.LenderExceptionHandler;
import com.geointelli.ai.property.service.dto.*;
import com.geointelli.ai.property.service.entity.LenderApplicationStage;
import com.geointelli.ai.property.service.entity.User;
import com.geointelli.ai.property.service.exception.KeycloakRoleException;
import com.geointelli.ai.property.service.service.CurrentUserService;
import com.geointelli.ai.property.service.service.LenderApplicationImportService;
import com.geointelli.ai.property.service.service.LenderApplicationService;
import com.geointelli.ai.property.service.service.LenderOrganizationService;

/** HTTP binding and safe errors, separate from actual database-backed workflow coverage. */
class LenderApplicationControllerTest {
    private final LenderApplicationService applications = mock(LenderApplicationService.class);
    private final LenderApplicationImportService imports = mock(LenderApplicationImportService.class);
    private final LenderOrganizationService organizations = mock(LenderOrganizationService.class);
    private final CurrentUserService currentUser = mock(CurrentUserService.class);
    private final LenderCollateralAnalysisService collateralAnalysis = mock(LenderCollateralAnalysisService.class);
    private MockMvc mvc;

    @BeforeEach
    void setup() {
        User user = new User();
        user.setId(7L);
        when(currentUser.getCurrentUserEntity()).thenReturn(user);
        mvc = MockMvcBuilders.standaloneSetup(new LenderApplicationController(applications, imports, collateralAnalysis, currentUser),
                new LenderOrganizationController(organizations, currentUser))
            .setControllerAdvice(new LenderExceptionHandler(), new GlobalExceptionHandler())
            .setMessageConverters(new MappingJackson2HttpMessageConverter(new ObjectMapper().registerModule(new JavaTimeModule())))
            .build();
    }

    private LenderApplicationDTO application() {
        return new LenderApplicationDTO(5L, 1L, 7L, "Applicant", null, null, new BigDecimal("100000.00"),
                "USD", LenderApplicationStage.DRAFT, LenderLoanType.UNKNOWN, null, null, null, null, null, null, null, null, null);
    }

    @Test
    void createAndDetailsUseAuthenticatedActorAndExplicitOrganization() throws Exception {
        when(applications.create(eq(7L), eq(1L), any())).thenReturn(application());
        mvc.perform(post("/api/lender/applications?organizationId=1").contentType(MediaType.APPLICATION_JSON)
                .content("{\"applicantName\":\"Applicant\",\"requestedAmount\":100000}"))
            .andExpect(status().isCreated())
            .andExpect(header().string("Location", "/api/lender/applications/5?organizationId=1"))
            .andExpect(jsonPath("$.id").value(5));
        when(applications.get(7L, 1L, 5L)).thenReturn(application());
        mvc.perform(get("/api/lender/applications/5?organizationId=1")).andExpect(status().isOk())
            .andExpect(jsonPath("$.organizationId").value(1));
    }

    @Test
    void listBindsStageAndEmptyPagination() throws Exception {
        when(applications.list(7L, 1L, 2, 5, LenderApplicationStage.FUNDED))
            .thenReturn(new CrmPageDTO<>(List.of(), 2, 5, 0, 0));
        mvc.perform(get("/api/lender/applications?organizationId=1&page=2&size=5&stage=FUNDED"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.content").isEmpty());
    }

    @Test
    void patchBindsPresenceAndExplicitNullWithoutClearingOtherFields() throws Exception {
        when(applications.update(eq(7L), eq(1L), eq(5L), any())).thenReturn(application());
        mvc.perform(patch("/api/lender/applications/5?organizationId=1").contentType(MediaType.APPLICATION_JSON)
                .content("{\"notes\":null,\"stage\":\"SUBMITTED\"}")).andExpect(status().isOk());
        verify(applications).update(eq(7L), eq(1L), eq(5L), argThat(request ->
            request.isNotesProvided() && request.getNotes() == null && request.isStageProvided()
                && request.getStage() == LenderApplicationStage.SUBMITTED && !request.isRequestedAmountProvided()));
    }

    @Test
    void importsBindSnapshotAndUseStaticRoute() throws Exception {
        when(imports.importApplications(eq(7L), eq(1L), any())).thenReturn(
            new LenderApplicationImportResult(1, 0, 0, 0, List.of(
                new LenderApplicationImportResult.RowResult(1, "CREATED", 5L, null, null))));
        mvc.perform(post("/api/lender/applications/import?organizationId=1").contentType(MediaType.APPLICATION_JSON)
                .content("{\"source\":\"PARTNER\",\"rows\":[{\"externalId\":\"A\",\"applicantName\":\"Applicant\","
                    + "\"requestedAmount\":100000,\"currency\":\"USD\",\"stage\":\"DRAFT\"}]}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.created").value(1))
            .andExpect(jsonPath("$.rows[0].applicationId").value(5));
    }

    private static final String AMOUNT_RULE = "must be positive, at most 100,000,000, with at most two decimals";

    @Test
    void amountAboveTheLimitIs400OnCreateAndUpdateBeforeTheService() throws Exception {
        mvc.perform(post("/api/lender/applications?organizationId=1").contentType(MediaType.APPLICATION_JSON)
                .content("{\"applicantName\":\"Applicant\",\"requestedAmount\":99999999999999}"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.status").value(400))
            .andExpect(jsonPath("$.error").value("Bad Request"))
            .andExpect(jsonPath("$.message").value("requestedAmount: " + AMOUNT_RULE));
        mvc.perform(patch("/api/lender/applications/5?organizationId=1").contentType(MediaType.APPLICATION_JSON)
                .content("{\"requestedAmount\":99999999999999}"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.message").value("requestedAmount: " + AMOUNT_RULE));
        // Status changes that record an approved or funded amount follow the same rule
        mvc.perform(patch("/api/lender/applications/5?organizationId=1").contentType(MediaType.APPLICATION_JSON)
                .content("{\"stage\":\"APPROVED\",\"approvedAmount\":100000000.01}"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.message").value("approvedAmount: " + AMOUNT_RULE));
        mvc.perform(patch("/api/lender/applications/5?organizationId=1").contentType(MediaType.APPLICATION_JSON)
                .content("{\"stage\":\"FUNDED\",\"fundedAmount\":250000000}"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.message").value("fundedAmount: " + AMOUNT_RULE));
        verifyNoInteractions(applications);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-10", "0.001", "1.234", "1e2000000"})
    void otherBrokenAmountsAre400WithTheSameRule(String amount) throws Exception {
        mvc.perform(post("/api/lender/applications?organizationId=1").contentType(MediaType.APPLICATION_JSON)
                .content("{\"applicantName\":\"Applicant\",\"requestedAmount\":" + amount + "}"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.message").value("requestedAmount: " + AMOUNT_RULE));
        verifyNoInteractions(applications);
    }

    @Test
    void theLimitItselfAndOmittedAmountsAreAccepted() throws Exception {
        when(applications.create(eq(7L), eq(1L), any())).thenReturn(application());
        mvc.perform(post("/api/lender/applications?organizationId=1").contentType(MediaType.APPLICATION_JSON)
                .content("{\"applicantName\":\"Applicant\",\"requestedAmount\":100000000.00}"))
            .andExpect(status().isCreated());
        when(applications.update(eq(7L), eq(1L), eq(5L), any())).thenReturn(application());
        mvc.perform(patch("/api/lender/applications/5?organizationId=1").contentType(MediaType.APPLICATION_JSON)
                .content("{\"stage\":\"APPROVED\",\"approvedAmount\":100000000}"))
            .andExpect(status().isOk());
        mvc.perform(patch("/api/lender/applications/5?organizationId=1").contentType(MediaType.APPLICATION_JSON)
                .content("{\"notes\":\"Amounts omitted\"}"))
            .andExpect(status().isOk());
        verify(applications).update(eq(7L), eq(1L), eq(5L), argThat(request -> request.isNotesProvided()
            && !request.isRequestedAmountProvided() && !request.isApprovedAmountProvided()));
    }

    @Test
    void importRowAboveTheLimitDoesNotRejectTheWholeRequest() throws Exception {
        // The service rejects the row on its own; the request itself is not a 400
        when(imports.importApplications(eq(7L), eq(1L), any())).thenReturn(
            new LenderApplicationImportResult(1, 0, 0, 1, List.of(
                new LenderApplicationImportResult.RowResult(1, "CREATED", 5L, null, null),
                new LenderApplicationImportResult.RowResult(2, "REJECTED", null, "INVALID_ROW",
                    "requestedAmount: " + AMOUNT_RULE))));
        mvc.perform(post("/api/lender/applications/import?organizationId=1").contentType(MediaType.APPLICATION_JSON)
                .content("{\"source\":\"PARTNER\",\"rows\":["
                    + "{\"externalId\":\"A\",\"applicantName\":\"Applicant\",\"requestedAmount\":100000,"
                    + "\"currency\":\"USD\",\"stage\":\"DRAFT\"},"
                    + "{\"externalId\":\"B\",\"applicantName\":\"Applicant\",\"requestedAmount\":99999999999999,"
                    + "\"currency\":\"USD\",\"stage\":\"DRAFT\"}]}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.rejected").value(1))
            .andExpect(jsonPath("$.rows[0].message").doesNotExist())
            .andExpect(jsonPath("$.rows[1].status").value("REJECTED"))
            .andExpect(jsonPath("$.rows[1].errorCode").value("INVALID_ROW"))
            .andExpect(jsonPath("$.rows[1].message").value("requestedAmount: " + AMOUNT_RULE));
        verify(imports).importApplications(eq(7L), eq(1L), argThat(request -> request.rows().size() == 2
            && request.rows().get(1).requestedAmount().compareTo(new BigDecimal("99999999999999")) == 0));
    }

    @Test
    void pipelineUsesItsOwnStaticRoute() throws Exception {
        mvc.perform(get("/api/lender/pipeline?organizationId=1")).andExpect(status().isOk());
        verify(applications).pipeline(7L, 1L);
    }

    @Test
    void organizationCreationMembershipAndListingRoutes() throws Exception {
        var organization = new LenderOrganizationDTO(1L, "Lender", 7L);
        when(organizations.create(7L, "Lender")).thenReturn(organization);
        mvc.perform(post("/api/lender/organizations").contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"Lender\"}")).andExpect(status().isCreated())
            .andExpect(jsonPath("$.ownerUserId").value(7));
        when(organizations.list(7L)).thenReturn(List.of(organization));
        mvc.perform(get("/api/lender/organizations")).andExpect(status().isOk()).andExpect(jsonPath("$[0].id").value(1));
        when(organizations.members(7L, 1L)).thenReturn(List.of(
            new LenderMemberDTO(7L, "o@bank.example", "O", "W", true),
            new LenderMemberDTO(8L, "m@bank.example", "M", "B", false)));
        mvc.perform(get("/api/lender/organizations/1/members")).andExpect(status().isOk())
            .andExpect(jsonPath("$[1].userId").value(8));
        mvc.perform(post("/api/lender/organizations/1/members").contentType(MediaType.APPLICATION_JSON)
                .content("{\"userId\":8}")).andExpect(status().isNoContent());
        mvc.perform(delete("/api/lender/organizations/1/members/8")).andExpect(status().isNoContent());
        verify(organizations).addMember(7L, 1L, 8L);
        verify(organizations).removeMember(7L, 1L, 8L);
    }

    @Test
    void membersListGivesEmailAndNamesAndFlagsTheOwner() throws Exception {
        when(organizations.members(7L, 3L)).thenReturn(List.of(
            new LenderMemberDTO(7L, "owner@bank.example", "Olga", "Owner", true),
            new LenderMemberDTO(95L, "colleague@bank.example", "Cleo", "Banks", false),
            new LenderMemberDTO(96L, null, null, null, false)));

        mvc.perform(get("/api/lender/organizations/3/members"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(3))
            .andExpect(jsonPath("$[0].userId").value(7))
            .andExpect(jsonPath("$[0].email").value("owner@bank.example"))
            .andExpect(jsonPath("$[0].owner").value(true))
            .andExpect(jsonPath("$[1].userId").value(95))
            .andExpect(jsonPath("$[1].email").value("colleague@bank.example"))
            .andExpect(jsonPath("$[1].firstName").value("Cleo"))
            .andExpect(jsonPath("$[1].lastName").value("Banks"))
            .andExpect(jsonPath("$[1].owner").value(false))
            .andExpect(jsonPath("$[2].email").isEmpty())
            .andExpect(jsonPath("$[1].keycloakUserId").doesNotExist());
    }

    @Test
    void accountThatIsNotALenderIs409AndKeycloakDownIs503() throws Exception {
        doThrow(new ResponseStatusException(HttpStatus.CONFLICT, "This account is not a lender account."))
            .when(organizations).addMember(7L, 3L, 95L);
        mvc.perform(post("/api/lender/organizations/3/members").contentType(MediaType.APPLICATION_JSON)
                .content("{\"userId\":95}"))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.status").value(409))
            .andExpect(jsonPath("$.message").value("This account is not a lender account."));

        String unavailable =
            "The account's lender role cannot be checked right now; nobody was added. Try again later.";
        doThrow(KeycloakRoleException.unavailable(unavailable)).when(organizations).addMember(7L, 3L, 96L);
        mvc.perform(post("/api/lender/organizations/3/members").contentType(MediaType.APPLICATION_JSON)
                .content("{\"userId\":96}"))
            .andExpect(status().isServiceUnavailable())
            .andExpect(jsonPath("$.status").value(503))
            .andExpect(jsonPath("$.message").value(unavailable));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/lender/applications", "/api/lender/pipeline",
        "/api/lender/applications?organizationId=bad", "/api/lender/applications?organizationId=1&stage=BOGUS"})
    void missingOrInvalidScopeAndFiltersReturn400(String url) throws Exception {
        mvc.perform(get(url)).andExpect(status().isBadRequest());
        verifyNoInteractions(applications);
    }

    @ParameterizedTest
    @ValueSource(strings = {"{", "{\"stage\":\"BOGUS\"}", "{\"organizationId\":2}",
        "{\"approvedAt\":\"2020-01-01T00:00:00Z\"}", "{\"source\":\"OTHER\"}",
        "{\"loanType\":\"JUMBO\"}", "{\"loanType\":\"fha\"}", "{\"loanType\":\"\"}", "{\"loanType\":0}",
        "{\"loanType\":3}"})
    void unsupportedPatchFieldsAndInvalidJsonReturn400(String body) throws Exception {
        mvc.perform(patch("/api/lender/applications/5?organizationId=1").contentType(MediaType.APPLICATION_JSON)
                .content(body)).andExpect(status().isBadRequest());
        verifyNoInteractions(applications);
    }

    @Test
    void loanTypeIsReadByNameOnly() throws Exception {
        // A number would otherwise be read as a position in the enum (3 = USDA)
        mvc.perform(post("/api/lender/applications?organizationId=1").contentType(MediaType.APPLICATION_JSON)
                .content("{\"applicantName\":\"Applicant\",\"requestedAmount\":100000,\"loanType\":3}"))
            .andExpect(status().isBadRequest());
        mvc.perform(post("/api/lender/applications/import?organizationId=1").contentType(MediaType.APPLICATION_JSON)
                .content("{\"source\":\"PARTNER\",\"rows\":[{\"externalId\":\"A\",\"applicantName\":\"Applicant\","
                    + "\"requestedAmount\":100000,\"currency\":\"USD\",\"stage\":\"DRAFT\",\"loanType\":1}]}"))
            .andExpect(status().isBadRequest());
        verifyNoInteractions(applications, imports);

        // Names still bind, with surrounding spaces ignored as before, and null stays an explicit null
        when(applications.update(eq(7L), eq(1L), eq(5L), any())).thenReturn(application());
        mvc.perform(patch("/api/lender/applications/5?organizationId=1").contentType(MediaType.APPLICATION_JSON)
                .content("{\"loanType\":\" FHA \"}")).andExpect(status().isOk());
        mvc.perform(patch("/api/lender/applications/5?organizationId=1").contentType(MediaType.APPLICATION_JSON)
                .content("{\"loanType\":null}")).andExpect(status().isOk());
        verify(applications).update(eq(7L), eq(1L), eq(5L), argThat(request ->
            request.isLoanTypeProvided() && request.getLoanType() == LenderLoanType.FHA));
        verify(applications).update(eq(7L), eq(1L), eq(5L), argThat(request ->
            request.isLoanTypeProvided() && request.getLoanType() == null));
    }

    @Test
    void missingIdentityStopsBeforeTransactionalService() throws Exception {
        when(currentUser.getCurrentUserEntity()).thenThrow(new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Bearer token required"));
        mvc.perform(get("/api/lender/applications?organizationId=1")).andExpect(status().isUnauthorized());
        verifyNoInteractions(applications);
    }

    @Test
    void safeNotFoundConflictAndInvalidInputResponses() throws Exception {
        when(applications.get(7L, 1L, 5L)).thenThrow(new ResponseStatusException(HttpStatus.NOT_FOUND, "Application not found"));
        mvc.perform(get("/api/lender/applications/5?organizationId=1")).andExpect(status().isNotFound());
        when(applications.update(eq(7L), eq(1L), eq(5L), any()))
            .thenThrow(new ResponseStatusException(HttpStatus.CONFLICT, "Unsupported application transition"));
        mvc.perform(patch("/api/lender/applications/5?organizationId=1").contentType(MediaType.APPLICATION_JSON)
                .content("{\"stage\":\"FUNDED\"}")).andExpect(status().isConflict());
        when(applications.create(eq(7L), eq(1L), any())).thenThrow(new IllegalArgumentException("requestedAmount is required"));
        mvc.perform(post("/api/lender/applications?organizationId=1").contentType(MediaType.APPLICATION_JSON)
                .content("{}")).andExpect(status().isBadRequest());
    }

    @Test
    void concurrentReferenceFailuresDoNotExposeSql() throws Exception {
        when(applications.create(eq(7L), eq(1L), any())).thenThrow(new DataIntegrityViolationException("private SQL details"));
        mvc.perform(post("/api/lender/applications?organizationId=1").contentType(MediaType.APPLICATION_JSON).content("{}"))
            .andExpect(status().isConflict()).andExpect(jsonPath("$.message").value(
                "The lender record conflicts with an existing record or a reference changed; refresh and retry"));
    }

    @Test
    void collateralAnalysisReturnsLoanCollateralLtvAndDisclaimer() throws Exception {
        var collateral = new LenderCollateralAnalysisDTO.Collateral("supported", new BigDecimal("400000.00"), null, null,
                "high", LocalDate.of(2026, 11, 1), "v3", List.of());
        var ltv = new LenderCollateralAnalysisDTO.Ltv(LenderCollateralAnalysisDTO.LTV_AVAILABLE, new BigDecimal("75.00"), List.of());
        when(collateralAnalysis.analyze(7L, 42L, 15L)).thenReturn(new LenderCollateralAnalysisDTO(15L, 42L, 100L, "USD",
                new BigDecimal("300000.00"), LenderCollateralAnalysisDTO.BASIS_APPROVED, collateral, ltv,
                LenderCollateralAnalysisDTO.DISCLAIMER));

        mvc.perform(get("/api/lender/applications/15/collateral-analysis?organizationId=42"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.applicationId").value(15))
                .andExpect(jsonPath("$.loanAmountBasis").value("APPROVED"))
                .andExpect(jsonPath("$.collateral.valuationDate").value("2026-11-01"))
                .andExpect(jsonPath("$.collateral.confidence").value("high"))
                .andExpect(jsonPath("$.ltv.status").value("AVAILABLE"))
                .andExpect(jsonPath("$.ltv.percent").value(75.00))
                .andExpect(jsonPath("$.disclaimer").value(LenderCollateralAnalysisDTO.DISCLAIMER));
    }

    @Test
    void collateralAnalysisUnavailableLtvKeepsNullPercent() throws Exception {
        var ltv = new LenderCollateralAnalysisDTO.Ltv(LenderCollateralAnalysisDTO.LTV_UNAVAILABLE, null,
                List.of(LenderCollateralAnalysisDTO.NO_COLLATERAL_PROPERTY));
        when(collateralAnalysis.analyze(7L, 42L, 15L)).thenReturn(new LenderCollateralAnalysisDTO(15L, 42L, null, "USD",
                new BigDecimal("300000.00"), LenderCollateralAnalysisDTO.BASIS_APPROVED, null, ltv,
                LenderCollateralAnalysisDTO.DISCLAIMER));

        mvc.perform(get("/api/lender/applications/15/collateral-analysis?organizationId=42"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ltv.status").value("UNAVAILABLE"))
                .andExpect(jsonPath("$.ltv.percent").doesNotExist())
                .andExpect(jsonPath("$.ltv.reasons[0]").value("NO_COLLATERAL_PROPERTY"));
    }

    @Test
    void collateralAnalysisErrors() throws Exception {
        mvc.perform(get("/api/lender/applications/15/collateral-analysis")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/lender/applications/abc/collateral-analysis?organizationId=42"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(collateralAnalysis);

        when(collateralAnalysis.analyze(7L, 42L, 0L)).thenThrow(new IllegalArgumentException("id must be positive"));
        mvc.perform(get("/api/lender/applications/0/collateral-analysis?organizationId=42"))
                .andExpect(status().isBadRequest());
        when(collateralAnalysis.analyze(7L, 42L, 16L))
                .thenThrow(new ResponseStatusException(HttpStatus.NOT_FOUND, "Application not found"));
        mvc.perform(get("/api/lender/applications/16/collateral-analysis?organizationId=42"))
                .andExpect(status().isNotFound());
    }

    @Test
    void collateralAnalysisWithoutTokenReturns401() throws Exception {
        when(currentUser.getCurrentUserEntity()).thenThrow(new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Bearer token required"));
        mvc.perform(get("/api/lender/applications/15/collateral-analysis?organizationId=42"))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(collateralAnalysis);
    }
}

