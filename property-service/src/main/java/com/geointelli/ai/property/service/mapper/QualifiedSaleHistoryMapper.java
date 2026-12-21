package com.geointelli.ai.property.service.mapper;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

import org.mapstruct.Named;
import org.springframework.stereotype.Component;

import com.geointelli.ai.property.service.dto.SaleDTO;
import com.geointelli.ai.property.service.entity.Property;
import com.geointelli.ai.property.service.service.impl.QualifiedSaleRule;

import lombok.RequiredArgsConstructor;

/**
 * The sale history of {@link PropertyMapper#toDTO}: only the property's qualified market sales, newest first
 * (SCRUM-228, {@link QualifiedSaleRule}). It filters the sales already loaded with the property, so it sends no query
 * of its own. Only reads are filtered: {@link PropertyMapper#toEntity} still keeps every sale it is given.
 */
@Component
@RequiredArgsConstructor
public class QualifiedSaleHistoryMapper {

    /** MapStruct qualifier of {@link #qualifiedSales}. */
    public static final String QUALIFIED_SALES = "qualifiedSales";

    private final QualifiedSaleRule rule;
    private final SaleMapper saleMapper;

    /** The qualified sales of the property, newest first; an empty list when it has none. */
    @Named(QUALIFIED_SALES)
    public List<SaleDTO> qualifiedSales(Property property) {
        if (property == null) return new ArrayList<>();
        String countyFips = property.getCounty() == null ? null : property.getCounty().getFipsCode();
        return rule.qualifiedNewestFirst(property.getSales(), countyFips).stream()
                .map(saleMapper::toDTO)
                .collect(Collectors.toCollection(ArrayList::new));
    }
}
