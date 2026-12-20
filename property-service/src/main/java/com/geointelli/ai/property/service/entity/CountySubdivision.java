package com.geointelli.ai.property.service.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

/**
 * A subdivision of a county (table {@code county_subdivisions}, migration V68, SCRUM-224): for now the 169 Connecticut
 * towns, each inside its planning region (a row of {@code counties}).
 * <p>
 * Two levels, as the Census defines them:
 * <ul>
 *   <li>a <b>town</b> (TOWN, CITY, BOROUGH, TOWNSHIP or VILLAGE) is a county subdivision: 10-digit {@code geoid} that
 *       starts with the 5-digit FIPS code of its county, and no parent;</li>
 *   <li>a borough or city <b>inside a town</b> is a Census place: 7-digit {@code geoid}, and its town as parent.</li>
 * </ul>
 * Where a county has towns, a parcel number (folio) is unique only within its town, so a property names its town in
 * {@link Property#getCountySubdivision()} (SCRUM-226). Not to be confused with {@link Property#getSubdivision()}, the
 * plat subdivision (the name of a development) reported by the county.
 * <p>
 * Rows are loaded from CSV files outside the application; the application only reads them.
 */
@Entity
@Table(name = "county_subdivisions")
@Getter
@Setter
@ToString
public class CountySubdivision extends AuditableEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** The county the subdivision lies in; for Connecticut, its planning region. */
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "county_id", nullable = false)
    @ToString.Exclude
    private County county;

    /** For a borough or city inside a town, that town; null for a town. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "parent_subdivision_id")
    @ToString.Exclude
    private CountySubdivision parentSubdivision;

    /** Census code: 10 digits for a town (county FIPS + 5 digits), 7 digits for a place inside a town. */
    @Column(nullable = false, length = 10)
    private String geoid;

    @Column(nullable = false, length = 120)
    private String name;

    /** TOWN, CITY, BOROUGH, TOWNSHIP or VILLAGE. */
    @Column(nullable = false, length = 20)
    private String type;
}
