package com.geointelli.ai.property.service.entity;

import java.math.BigDecimal;
import java.time.LocalDate;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.Getter;
import lombok.Setter;

/**
 * Crime score of one county for one method version (SCRUM-207). It describes the whole county, never one address. A
 * county without a published figure has no row. Rows are inserted by the migrations; the application only reads them.
 */
@Entity
@Table(name = "county_crime_scores", uniqueConstraints = @UniqueConstraint(
        name = "uq_county_crime_scores_county_method", columnNames = {"county_id", "method_version"}))
@Getter
@Setter
public class CountyCrimeScore extends AuditableEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "county_id", nullable = false)
    private County county;

    /** How the score was obtained, for example {@code fdle-rate-percentile-v1}. */
    @Column(name = "method_version", nullable = false, length = 32)
    private String methodVersion;

    /** 0 to 100; a higher score means more reported crime. */
    @Column(nullable = false, precision = 5, scale = 2)
    private BigDecimal score;

    /** The source's own value and its scale; both null when they do not differ from the score. */
    @Column(name = "source_value", precision = 12, scale = 2)
    private BigDecimal sourceValue;
    @Column(name = "source_scale", length = 120)
    private String sourceScale;

    /** The source's own rating label; null when it gives none. */
    @Column(name = "rating_label", length = 60)
    private String ratingLabel;

    @Column(name = "source_name", nullable = false, length = 255)
    private String sourceName;
    @Column(name = "source_url", nullable = false, length = 500)
    private String sourceUrl;

    /** Year the figures describe. */
    @Column(name = "data_year", nullable = false)
    private Integer dataYear;
    /** Day the figures were collected from the source. */
    @Column(name = "collected_on", nullable = false)
    private LocalDate collectedOn;
}
