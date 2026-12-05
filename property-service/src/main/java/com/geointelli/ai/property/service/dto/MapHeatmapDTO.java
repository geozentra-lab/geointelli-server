package com.geointelli.ai.property.service.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonInclude;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * The ZIP heatmap of one county (SCRUM-215), as returned by {@code GET /api/map/heatmap}: every ZIP area of the
 * county with its outline and the six values of the map's heatmap views, so the frontend switches views without a
 * new request. Each value states its period, its source and a status: it is given only when the evidence supports
 * it, and a ZIP without evidence is {@code NO_DATA}, never 0.
 */
@Data
public class MapHeatmapDTO {

    /** The evidence supports the value: {@code value} is filled. */
    public static final String STATUS_AVAILABLE = MarketInventoryDemandDTO.STATUS_AVAILABLE;
    /** Some evidence, but less than the documented minimum: {@code value} is null. */
    public static final String STATUS_INSUFFICIENT_DATA = MarketInventoryDemandDTO.STATUS_INSUFFICIENT_DATA;
    /** No evidence for this value and ZIP: {@code value} is null. */
    public static final String STATUS_NO_DATA = MarketInventoryDemandDTO.STATUS_NO_DATA;

    @Schema(description = "The county the ZIP areas lie in")
    private CountyDTO county;

    @Schema(description = "The six values of each ZIP, in display order: code, name, unit and definition")
    private List<MetricDefinitionDTO> metrics = new ArrayList<>();

    @Schema(description = "Providers the values come from: one listing provider and one rent provider for the "
            + "whole answer, so the ZIPs can be compared")
    private SourcesDTO sources = new SourcesDTO();

    @Schema(description = "Number of ZIP areas returned", example = "84")
    private int count;

    @Schema(description = "Every ZIP area of the county, by ZIP code; empty when none is loaded")
    private List<ZipFeatureDTO> features = new ArrayList<>();

    @Schema(description = "Per metric code: the smallest and largest AVAILABLE value, for the legend")
    private Map<String, LegendDTO> legend = new LinkedHashMap<>();

    @Schema(description = "Why the map is empty or has no values for the county; null otherwise",
            example = "No ZIP areas (Census ZCTA) are loaded for Miami-Dade, FL")
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private String message;

    /** The county of the heatmap. */
    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class CountyDTO {

        @Schema(description = "Five-digit county FIPS code", example = "12086")
        private String fips;

        @Schema(description = "County name", example = "Miami-Dade")
        private String name;

        @Schema(description = "Two-letter code of its state", example = "FL")
        private String state;
    }

    /** What one of the six values means. */
    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class MetricDefinitionDTO {

        @Schema(description = "Key of the value in each feature's metrics and in the legend", example = "price")
        private String code;

        @Schema(description = "Display name", example = "Median listing price")
        private String name;

        @Schema(description = "USD, USD_PER_SQFT, COUNT, PERCENT or USD_PER_MONTH", example = "USD")
        private String unit;

        @Schema(description = "How the value is obtained",
                example = "Median asking price of the homes for sale in the ZIP's newest month")
        private String definition;
    }

    /** The providers used, and the others that have data for the county's ZIPs. */
    @Data
    public static class SourcesDTO {

        @Schema(description = "Listing provider of price, price per sqft, active listings and price change; null "
                + "when none has data", example = "REALTOR_COM_RESEARCH")
        private String market;

        @Schema(description = "Number of the county's ZIPs the listing provider covers", example = "80")
        private int marketZips;

        @Schema(description = "Other listing providers with data for the county's ZIPs; not used")
        private List<String> otherMarketSources = new ArrayList<>();

        @Schema(description = "Rent provider of rent and gross yield; null when none has data",
                example = "ZILLOW_ZORI")
        private String rent;

        @Schema(description = "Rent type of that provider: ASKING (advertised) or ACHIEVED (paid)", example = "ASKING")
        private String rentType;

        @Schema(description = "Number of the county's ZIPs the rent provider covers", example = "75")
        private int rentZips;

        @Schema(description = "Other rent providers and types with data for the county's ZIPs, as SOURCE (TYPE); "
                + "not used", example = "[\"HUD_FMR (ACHIEVED)\"]")
        private List<String> otherRentSources = new ArrayList<>();
    }

    /** One ZIP area with its values. */
    @Data
    public static class ZipFeatureDTO {

        @Schema(description = "Five-digit ZCTA code, the same digits as the ZIP code; also the label", example = "33139")
        private String zcta;

        @Schema(description = "Land area in square metres; null when the source gives none", example = "7300000")
        private Long landAreaM2;

        @Schema(description = "Outline: a GeoJSON MultiPolygon in WGS 84, simplified for display (Census ZCTA, an "
                + "area approximation of the USPS ZIP code)")
        private GeometryDTO geometry;

        @Schema(description = "A GeoJSON Point inside the area, where the value pin goes")
        private GeometryDTO labelPoint;

        @Schema(description = "The values by metric code: price, pricePerSqft, activeListings, priceChange12m, rent, "
                + "grossYield")
        private Map<String, MetricValueDTO> metrics = new LinkedHashMap<>();
    }

    /** One value of one ZIP: its period, source and how well the evidence supports it. */
    @Data
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public static class MetricValueDTO {

        @Schema(description = "The value; null unless the status is AVAILABLE", example = "1050000")
        private BigDecimal value;

        @Schema(description = "USD, USD_PER_SQFT, COUNT, PERCENT or USD_PER_MONTH", example = "USD")
        private String unit;

        @Schema(description = "AVAILABLE, INSUFFICIENT_DATA or NO_DATA", example = "AVAILABLE")
        private String status;

        @Schema(description = "Why the value is not AVAILABLE; null when it is",
                example = "6 active listings in 2026-10, at least 10 are needed")
        private String statusReason;

        @Schema(description = "Provider of the value (for grossYield, of the price)", example = "REALTOR_COM_RESEARCH")
        private String source;

        @Schema(description = "First day the value covers (for grossYield, the price's month)", example = "2026-10-01")
        private LocalDate periodStart;

        @Schema(description = "Last day the value covers (for grossYield, the price's month)", example = "2026-10-31")
        private LocalDate periodEnd;

        @Schema(description = "Listing values: active listings of the month the value is based on", example = "412")
        private Integer sampleSize;

        @Schema(description = "priceChange12m: the median asking price one year earlier", example = "952000")
        private BigDecimal previousValue;

        @Schema(description = "priceChange12m: first day of the month compared with", example = "2025-10-01")
        private LocalDate previousPeriodStart;

        @Schema(description = "priceChange12m: last day of the month compared with", example = "2025-10-31")
        private LocalDate previousPeriodEnd;

        @Schema(description = "rent and grossYield: ASKING (advertised) or ACHIEVED (paid) rent", example = "ASKING")
        private String rentType;

        @Schema(description = "grossYield: provider of the rent", example = "ZILLOW_ZORI")
        private String rentSource;

        @Schema(description = "grossYield: first day of the rent's period", example = "2026-10-01")
        private LocalDate rentPeriodStart;

        @Schema(description = "grossYield: last day of the rent's period", example = "2026-10-31")
        private LocalDate rentPeriodEnd;
    }

    /** Range of one metric over the ZIPs where it is AVAILABLE. */
    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class LegendDTO {

        @Schema(description = "Unit of min and max", example = "USD")
        private String unit;

        @Schema(description = "Smallest AVAILABLE value; null when none is", example = "395000")
        private BigDecimal min;

        @Schema(description = "Largest AVAILABLE value; null when none is", example = "1850000")
        private BigDecimal max;

        @Schema(description = "Number of ZIPs where the value is AVAILABLE", example = "80")
        private int available;
    }
}
