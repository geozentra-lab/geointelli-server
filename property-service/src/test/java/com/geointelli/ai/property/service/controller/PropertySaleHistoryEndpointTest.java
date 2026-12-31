package com.geointelli.ai.property.service.controller;

import static org.hamcrest.Matchers.hasSize;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import com.geointelli.ai.property.service.service.impl.PropertySearchMetadataServiceImpl;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;

import com.geointelli.ai.property.service.client.MiamiDadeApiClient;
import com.geointelli.ai.property.service.entity.Property;
import com.geointelli.ai.property.service.mapper.AddressMapperImpl;
import com.geointelli.ai.property.service.mapper.AssessmentMapperImpl;
import com.geointelli.ai.property.service.mapper.BuildingMapperImpl;
import com.geointelli.ai.property.service.mapper.GeometryMapperImpl;
import com.geointelli.ai.property.service.mapper.LandMapperImpl;
import com.geointelli.ai.property.service.mapper.OwnerMapperImpl;
import com.geointelli.ai.property.service.mapper.ParcelMapperImpl;
import com.geointelli.ai.property.service.mapper.PropertyMapperImpl;
import com.geointelli.ai.property.service.mapper.PropertyMapperSaleHistoryTest;
import com.geointelli.ai.property.service.mapper.QualifiedSaleHistoryMapper;
import com.geointelli.ai.property.service.mapper.SaleMapperImpl;
import com.geointelli.ai.property.service.mapper.TaxMapperImpl;
import com.geointelli.ai.property.service.mapper.external.ExternalAddressMapper;
import com.geointelli.ai.property.service.mapper.external.ExternalAssessmentMapper;
import com.geointelli.ai.property.service.mapper.external.ExternalBuildingMapper;
import com.geointelli.ai.property.service.mapper.external.ExternalLandMapper;
import com.geointelli.ai.property.service.mapper.external.ExternalOwnerMapper;
import com.geointelli.ai.property.service.mapper.external.ExternalPropertyMapper;
import com.geointelli.ai.property.service.mapper.external.ExternalSaleMapper;
import com.geointelli.ai.property.service.mapper.external.ExternalTaxMapper;
import com.geointelli.ai.property.service.repository.OwnerRepository;
import com.geointelli.ai.property.service.repository.ParcelRepository;
import com.geointelli.ai.property.service.repository.PropertyRepository;
import com.geointelli.ai.property.service.service.CountyService;
import com.geointelli.ai.property.service.service.ExtraFeatureService;
import com.geointelli.ai.property.service.service.PropertySearchService;
import com.geointelli.ai.property.service.service.ValuationService;
import com.geointelli.ai.property.service.service.impl.PropertyServiceImpl;
import com.geointelli.ai.property.service.service.impl.QualifiedSaleRule;

/**
 * SCRUM-228 through the property endpoints: the real controller, service and mappers; only the database is mocked.
 * The sale history is filtered from the sales loaded with the property, so the repository is called once.
 */
@WebMvcTest(PropertyController.class)
@AutoConfigureMockMvc(addFilters = false)
@Import({PropertySearchMetadataServiceImpl.class, PropertyServiceImpl.class, PropertyMapperImpl.class, OwnerMapperImpl.class, AddressMapperImpl.class,
        AssessmentMapperImpl.class, BuildingMapperImpl.class, LandMapperImpl.class, SaleMapperImpl.class,
        TaxMapperImpl.class, ParcelMapperImpl.class, GeometryMapperImpl.class, QualifiedSaleHistoryMapper.class,
        QualifiedSaleRule.class})
class PropertySaleHistoryEndpointTest {

    @Autowired MockMvc mockMvc;

    @MockBean PropertyRepository propertyRepository;
    @MockBean CountyService countyService;
    @MockBean MiamiDadeApiClient miamiDadeApiClient;
    @MockBean ParcelRepository parcelRepository;
    @MockBean OwnerRepository ownerRepository;
    @MockBean ExternalPropertyMapper externalPropertyMapper;
    @MockBean ExternalOwnerMapper externalOwnerMapper;
    @MockBean ExternalAssessmentMapper externalAssessmentMapper;
    @MockBean ExternalSaleMapper externalSaleMapper;
    @MockBean ExternalLandMapper externalLandMapper;
    @MockBean ExternalTaxMapper externalTaxMapper;
    @MockBean ExternalBuildingMapper externalBuildingMapper;
    @MockBean ExternalAddressMapper externalAddressMapper;
    @MockBean PropertySearchService propertySearchService;
    @MockBean ExtraFeatureService extraFeatureService;
    @MockBean ValuationService valuationService;

    @Test
    @DisplayName("GET /api/properties/id/{id}: only the qualified sales, newest first, in one repository call")
    void byId() throws Exception {
        Property property = PropertyMapperSaleHistoryTest.property("12117", PropertyMapperSaleHistoryTest.history());
        when(propertyRepository.findById(1234L)).thenReturn(Optional.of(property));

        mockMvc.perform(get("/api/properties/id/1234"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(1234))
                .andExpect(jsonPath("$.sales", hasSize(2)))
                .andExpect(jsonPath("$.sales[0].id").value(1))
                .andExpect(jsonPath("$.sales[0].saleDate").value("2024-03-10"))
                .andExpect(jsonPath("$.sales[0].salePrice").value(420000))
                .andExpect(jsonPath("$.sales[0].qualifiedFlag").value("01"))
                .andExpect(jsonPath("$.sales[1].id").value(7))
                .andExpect(jsonPath("$.sales[1].saleDate").value("2003-09-30"))
                .andExpect(jsonPath("$.excludedSaleCount").value(5));

        verify(propertyRepository).findById(1234L);
        verifyNoMoreInteractions(propertyRepository);
    }

    @Test
    @DisplayName("GET /api/properties/{folio}?countyId=: the same qualified history")
    void byFolio() throws Exception {
        Property property = PropertyMapperSaleHistoryTest.property("12117", PropertyMapperSaleHistoryTest.history());
        when(propertyRepository.findAllByFolioAndCounty_Id("3419305BB0000210", 7L)).thenReturn(List.of(property));

        mockMvc.perform(get("/api/properties/3419305BB0000210").param("countyId", "7"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sales", hasSize(2)))
                .andExpect(jsonPath("$.sales[0].id").value(1))
                .andExpect(jsonPath("$.sales[1].id").value(7))
                .andExpect(jsonPath("$.excludedSaleCount").value(5));

        verify(propertyRepository).findAllByFolioAndCounty_Id("3419305BB0000210", 7L);
        verifyNoMoreInteractions(propertyRepository);
    }

    @Test
    @DisplayName("Only non-qualified sales: an empty history that says how many transfers were left out")
    void onlyNonQualified() throws Exception {
        Property property = PropertyMapperSaleHistoryTest.property("12117",
                PropertyMapperSaleHistoryTest.sale(2, "2021-06-02", "100", "11", "Corrective deed"),
                PropertyMapperSaleHistoryTest.sale(3, "2019-01-15", "350000", "30", "Between relatives"));
        when(propertyRepository.findById(1234L)).thenReturn(Optional.of(property));

        mockMvc.perform(get("/api/properties/id/1234"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sales", hasSize(0)))
                .andExpect(jsonPath("$.excludedSaleCount").value(2));
    }

    @Test
    @DisplayName("A county without qualification data: an empty history, every recorded sale counted as left out")
    void countyWithoutData() throws Exception {
        Property property = PropertyMapperSaleHistoryTest.property("06037", PropertyMapperSaleHistoryTest.history());
        when(propertyRepository.findById(1234L)).thenReturn(Optional.of(property));

        mockMvc.perform(get("/api/properties/id/1234"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sales", hasSize(0)))
                .andExpect(jsonPath("$.excludedSaleCount").value(7));
    }

    @Test
    @DisplayName("A property that was never sold: an empty history and excludedSaleCount 0, never null")
    void neverSold() throws Exception {
        when(propertyRepository.findById(1234L)).thenReturn(Optional.of(PropertyMapperSaleHistoryTest.property("12117")));

        mockMvc.perform(get("/api/properties/id/1234"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sales", hasSize(0)))
                .andExpect(jsonPath("$.excludedSaleCount").value(0));
    }
}
