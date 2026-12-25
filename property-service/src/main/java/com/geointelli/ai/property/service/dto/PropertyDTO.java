package com.geointelli.ai.property.service.dto;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

@Data
public class PropertyDTO {

    private Long id;

    private String folio;

    private Long countyId;
    private String countyName;
    private Long stateId;
    private String stateCode;
    private String stateName;

    private String parentFolio;

    private Long parentPropertyId;

    private BigDecimal bathroomCount;

    private BigDecimal bedroomCount;

    private Double halfBathroomCount;

    private BigDecimal buildingActualArea;

    private BigDecimal buildingBaseArea;

    private BigDecimal buildingEffectiveArea;

    private BigDecimal buildingGrossArea;

    private BigDecimal buildingHeatedArea;

    private String dorCode;

    private String dorDescription;

    private String neighborhood;

    private String neighborhoodDescription;

    private Double lotSize;

    private Integer floorCount;

    private Integer unitCount;

    private String yearBuilt;

    private String municipality;

    private String subdivision;

    private String primaryZone;

    private String primaryZoneDescription;

    private String status;

    private String showCurrentValuesFlag;

    private String message;

    private AddressDTO address;

    private List<OwnerDTO> owners;

    private List<AssessmentDTO> assessments;

    private List<BuildingDTO> buildings;

    private List<LandDTO> lands;

    @Schema(description = "Sale history: qualified (real, arm's-length market) sales only, newest first. Transfers "
        + "between relatives, deeds under $10,000, foreclosures, corrective deeds, multi-parcel sales and sales with a "
        + "blank or unknown qualification code are left out, by the reviewed per-county rules of "
        + "market/sale-qualification-codes.csv. Empty when the county has no qualification rules. See "
        + "docs/property-sale-history.md.")
    private List<SaleDTO> sales;

    @Schema(description = "Number of the property's recorded sales left out of sales because they are not qualified "
        + "market sales (or the county has no qualification rules); never null. sales empty with excludedSaleCount 0: "
        + "no recorded sale; sales empty with excludedSaleCount above 0: recorded transfers, none of them a qualified "
        + "sale.", example = "3")
    private int excludedSaleCount;

    private List<TaxDTO> taxes;

    private List<ParcelDTO> parcels = new ArrayList<>();
}
