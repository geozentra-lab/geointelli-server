package com.geointelli.ai.property.service.entity;

import jakarta.persistence.UniqueConstraint;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

/**
 * A property. Its parcel number ({@code folio}) is unique per county and town: {@code uq_properties_county_folio}
 * (V69) is a unique index on {@code (county_id, folio, subdivision_id) NULLS NOT DISTINCT WHERE folio IS NOT NULL}.
 * Where a county has no towns (Florida, Arizona), {@code subdivision_id} is empty and the folio stays unique per
 * county; in Connecticut two towns of a region may use the same folio (SCRUM-224, SCRUM-226).
 */
@Entity
@Table(name = "properties", uniqueConstraints = @UniqueConstraint(
    name = "uq_properties_county_folio", columnNames = {"county_id", "folio", "subdivision_id"}))
@Getter
@Setter
@ToString
@NoArgsConstructor
@AllArgsConstructor
public class Property extends AuditableEntity {

    @Id
    @GeneratedValue
    private Long id;

    @Column
    private String folio;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "county_id")
    @ToString.Exclude
    private County county;

    /**
     * The town that assesses the property, where its county has towns (Connecticut); null elsewhere. Not the plat
     * {@link #subdivision} below.
     */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "subdivision_id")
    @ToString.Exclude
    private CountySubdivision countySubdivision;

    private String parentFolio;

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

    private BigDecimal floorCount;

    private Integer unitCount;

    private String yearBuilt;

    private String municipality;

    private String subdivision;

    private String primaryZone;

    private String primaryZoneDescription;

    private String status;

    private String showCurrentValuesFlag;

    private String message;

    @ManyToMany
    @JoinTable(
        name = "property_owner",
        joinColumns = @JoinColumn(name = "property_id"),
        inverseJoinColumns = @JoinColumn(name = "owner_id")
    )
    private List<Owner> owners;

    @OneToMany(mappedBy = "property", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<Assessment> assessments = new ArrayList<>();

    @OneToMany(mappedBy = "property", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<Building> buildings = new ArrayList<>();

    @OneToMany(mappedBy = "property", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<Land> lands = new ArrayList<>();

    @OneToMany(mappedBy = "property", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<Sale> sales = new ArrayList<>();

    @OneToMany(mappedBy = "property", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<Tax> taxes = new ArrayList<>();

    @OneToMany(mappedBy = "property", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<Parcel> parcels = new ArrayList<>();

    @OneToMany(mappedBy = "property", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<ExtraFeature> extraFeatures = new ArrayList<>();

    @OneToOne(mappedBy = "property", cascade = CascadeType.ALL, orphanRemoval = true)
    private Address address;

    @OneToMany(mappedBy = "property", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<PropertyImage> images = new ArrayList<>();

    @OneToMany(
        mappedBy = "property",
        cascade = CascadeType.ALL,
        orphanRemoval = true
    )
    private List<Favorite> favorites = new ArrayList<>();

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "parent_property_id")
    @ToString.Exclude
    private Property parentProperty;

    @OneToMany(mappedBy = "parentProperty", cascade = CascadeType.ALL, orphanRemoval = true)
    @ToString.Exclude
    private List<Property> childProperties = new ArrayList<>();

    public void addParcel(Parcel parcel) {
    if (this.parcels == null || isImmutable(this.parcels)) {
        this.parcels = new ArrayList<>();
    }
    this.parcels.add(parcel);
    parcel.setProperty(this);
}

    public void setParcels(List<Parcel> parcels) {
        if (parcels == null) {
            this.parcels = new ArrayList<>();
        } else {
            this.parcels = new ArrayList<>(parcels);
        }
    }

    private boolean isImmutable(List<?> list) {
        return list.getClass().getName().contains("Immutable") || 
            list.getClass().getName().contains("Arrays$ArrayList");
    }
}
