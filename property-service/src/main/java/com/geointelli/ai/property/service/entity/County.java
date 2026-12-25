package com.geointelli.ai.property.service.entity;

import java.util.ArrayList;
import java.util.List;
import jakarta.persistence.*;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import lombok.Getter;
import lombok.Setter;

@Entity
@Table(name = "counties")
@Getter
@Setter
public class County extends AuditableEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 100)
    private String name;

    /**
     * 5-digit county FIPS code (V42; Seminole = 12117), or null when unknown. Read only: the reference data sets it.
     * V42 made the column CHAR(5), so it is mapped as CHAR: as a plain String, ddl-auto=validate expects varchar(5).
     */
    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "fips_code", length = 5, insertable = false, updatable = false)
    private String fipsCode;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "state_id", nullable = false)
    private State state;

    @OneToMany(mappedBy = "county")
    private List<Property> properties = new ArrayList<>();
}
