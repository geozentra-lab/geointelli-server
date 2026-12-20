package com.geointelli.ai.property.service.dto;

import com.fasterxml.jackson.annotation.JsonFormat;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.Instant;
import java.util.List;

/**
 * Composed lender dashboard (SCRUM-87 / SCRUM-117): the four lender cards for the same organization, in one response.
 * Each card is the response of its own service, unchanged. A card that could not be loaded keeps its place with
 * status ERROR and null figures; the other cards are kept.
 */
@Data
public class LenderDashboardDTO {

    public static final String STATUS_OK = "OK";
    public static final String STATUS_EMPTY = "EMPTY";
    public static final String STATUS_PARTIAL = "PARTIAL";

    public static final String CARD_APPLICATION_PIPELINE = "applicationPipeline";
    public static final String CARD_APPROVED_FUNDED = "approvedFunded";
    public static final String CARD_COLLATERAL_EXPOSURE = "collateralExposure";
    public static final String CARD_MORTGAGE_CONTEXT = "mortgageContext";

    @Schema(description = "Organization of every card; the current user is a member", example = "42")
    private Long organizationId;

    @Schema(description = "Name of the organization", example = "Sunshine Lending")
    private String organizationName;

    @Schema(description = "OK: every card loaded; EMPTY: every card loaded, the three organization cards are EMPTY "
            + "and no mortgage input was given; PARTIAL: some cards failed (see failedCards), the others are kept. "
            + "When none of the three organization cards can be loaded the request fails with 503 instead",
            example = STATUS_OK)
    private String status;

    @Schema(description = "Names of the cards with status ERROR; empty when every card loaded",
            example = "[\"collateralExposure\"]")
    private List<String> failedCards;

    @Schema(description = "When the dashboard was built (UTC)")
    @JsonFormat(shape = JsonFormat.Shape.STRING)
    private Instant generatedAt;

    @Schema(description = "Period of the approved and funded card (fromDate, toDate, UTC); the pipeline and "
            + "collateral cards show the current state and do not use a period")
    private LenderApprovedFundedCardDTO.Period period;

    @Schema(description = "Application pipeline card (SCRUM-113): applications by current stage")
    private LenderApplicationPipelineCardDTO applicationPipeline;

    @Schema(description = "Approved, funded and loan-mix card (SCRUM-114), over period")
    private LenderApprovedFundedCardDTO approvedFunded;

    @Schema(description = "Collateral and geographic exposure card (SCRUM-115)")
    private LenderCollateralExposureCardDTO collateralExposure;

    @Schema(description = "Mortgage context card (SCRUM-116) for the mortgage inputs given; UNAVAILABLE without any")
    private MortgageContextCardDTO mortgageContext;

    @Schema(description = "How the dashboard is built")
    private String note;
}
