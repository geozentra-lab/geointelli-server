package com.geointelli.ai.property.service.mapper;

import com.geointelli.ai.property.service.dto.ChildPropertyDTO;
import org.mapstruct.Mapping;

import org.mapstruct.CollectionMappingStrategy;
import org.mapstruct.Mapper;
import org.mapstruct.NullValueCheckStrategy; 

import com.geointelli.ai.property.service.config.IgnoreUnmappedMapperConfig;
import com.geointelli.ai.property.service.dto.PropertyDTO;
import com.geointelli.ai.property.service.entity.Property;

@Mapper(
    componentModel = "spring",
    collectionMappingStrategy = CollectionMappingStrategy.ADDER_PREFERRED, 
    nullValueCheckStrategy = NullValueCheckStrategy.ALWAYS,
    uses = {
        OwnerMapper.class,
        AddressMapper.class,
        AssessmentMapper.class,
        BuildingMapper.class,
        LandMapper.class,
        SaleMapper.class,
        TaxMapper.class,
        ParcelMapper.class,
        QualifiedSaleHistoryMapper.class
    },
    config = IgnoreUnmappedMapperConfig.class
)
public interface PropertyMapper {

    @Mapping(target = "countyId", source = "county.id")
    @Mapping(target = "countyName", source = "county.name")
    @Mapping(target = "stateId", source = "county.state.id")
    @Mapping(target = "stateCode", source = "county.state.code")
    @Mapping(target = "stateName", source = "county.state.name")
    @Mapping(target = "parentPropertyId", source = "parentProperty.id")
    // SCRUM-228: the sale history holds the qualified market sales only, newest first.
    @Mapping(target = "sales", source = "property", qualifiedByName = QualifiedSaleHistoryMapper.QUALIFIED_SALES)
    // How many recorded sales that history leaves out, so an empty history is not read as "never sold".
    @Mapping(target = "excludedSaleCount", source = "property",
        qualifiedByName = QualifiedSaleHistoryMapper.EXCLUDED_SALE_COUNT)
    PropertyDTO toDTO(Property property);
    
    @Mapping(target = "county", ignore = true)
    @Mapping(target = "parentProperty", ignore = true)
    Property toEntity(PropertyDTO propertyDTO);


    @Mapping(target = "countyId", source = "county.id")
    @Mapping(target = "countyName", source = "county.name")
    @Mapping(target = "stateId", source = "county.state.id")
    @Mapping(target = "stateCode", source = "county.state.code")
    @Mapping(target = "stateName", source = "county.state.name")
    @Mapping(target = "parentPropertyId", source = "parentProperty.id")
    ChildPropertyDTO toChildDTO(Property property);
}
