package com.geointelli.ai.property.service.service.impl;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

import com.geointelli.ai.property.service.service.CountyService;
import com.geointelli.ai.property.service.service.PropertyImageService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;

import com.geointelli.ai.property.service.entity.*;
import com.geointelli.ai.property.service.repository.*;
import com.geointelli.ai.property.service.service.CountyService;
import com.geointelli.ai.property.service.service.PropertyImageService;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;

class CsvImportServiceImplTest {
    @TempDir Path directory;
    private EntityManager entityManager;
    private PropertyImportMappingRepository mappings;
    private CsvImportServiceImpl service;
    private Property property;
    private County county;
    private PlatformTransactionManager transactionManager;
    private PropertyImportMapping existingMapping;
    private CountySubdivisionRepository towns;

    @BeforeEach
    void setUp() {
        entityManager = mock(EntityManager.class);
        mappings = mock(PropertyImportMappingRepository.class);
        transactionManager = mock(PlatformTransactionManager.class);
        when(transactionManager.getTransaction(any(TransactionDefinition.class)))
                .thenAnswer(invocation -> mock(TransactionStatus.class));
        county = new County();
        county.setId(1L);
        CountyService countyService = mock(CountyService.class);
        when(countyService.resolve("county", "state")).thenReturn(county);
        towns = mock(CountySubdivisionRepository.class);
        service = new CsvImportServiceImpl(mappings, entityManager, transactionManager,
                countyService, mock(PropertyImageService.class), towns);
        property = new Property();
        property.setId(900L);
        existingMapping = new PropertyImportMapping();
        existingMapping.setGeozentraProperty(property);
        when(mappings.findBySourceCountyAndSourceStateAndSourcePropertyId("county", "state", 12L))
                .thenReturn(Optional.of(existingMapping));
    }

    private Path csv(String contents) throws Exception {
        Path path = directory.resolve("input.csv");
        Files.writeString(path, contents);
        return path;
    }

    @Test
    void importsLandAdjustmentsWithoutIntegerCoercion() throws Exception {
        Path path = csv("property_id,adjusted_unit_price,calculated_value,depth,front_feet,land_use,landline_type,message,muni_zone,muni_zone_description,pa_zone_description,percent_condition,roll_year,total_adjustments,unit_type,units,use_code,zone\n"
                + "12,10.5,100,10,20,Residential,Primary,,,,,90,2025,107.52,SF,20,RES,A\n");

        service.importLands(path, "county", "state");

        ArgumentCaptor<Land> captor = ArgumentCaptor.forClass(Land.class);
        verify(entityManager).persist(captor.capture());
        assertEquals("107.52", captor.getValue().getTotalAdjustments());
        assertSame(property, captor.getValue().getProperty());
    }

    @Test
    void importsFractionalExtraFeatureUnitsWithoutTruncation() throws Exception {
        Path path = csv("property_id,actual_year_built,adjusted_unit_price,depreciated_value,description,message,percent_condition,roll_year,units,use_code\n"
                + "12,2020,10.5,100,Fence,,90,2025,107.52,FENCE\n");

        service.importExtraFeatures(path, "county", "state");

        ArgumentCaptor<ExtraFeature> captor = ArgumentCaptor.forClass(ExtraFeature.class);
        verify(entityManager).persist(captor.capture());
        assertEquals(107.52, captor.getValue().getUnits(), 0.000001);
        assertSame(property, captor.getValue().getProperty());
    }

    @Test
    void importsSalesUsingDatabaseCsvHeaders() throws Exception {
        Path path = csv("property_id,sale_id,sale_date,sale_price,sale_type,instrument_number,"
                + "official_record_book,official_record_page,encoded_record_book_and_page,sale_instrument,"
                + "document_stamps,qualified_flag,qualification_description,qualifiedsyear,qualified_source_code,"
                + "reason_code,review_code,grantor_name1,grantor_name2,grantee_name1,grantee_name2,vacant_flag,message\n"
                + "12,0007-A,2025-01-02,125000.50, Residential , 000123 ,100,20,100/20,WD,100,Y,Qualified,2025,PA,"
                + "R,V,Seller,,Buyer,,false,Imported\n");

        service.importSales(path, "county", "state");

        ArgumentCaptor<Sale> captor = ArgumentCaptor.forClass(Sale.class);
        verify(entityManager).persist(captor.capture());
        Sale sale = captor.getValue();
        assertEquals("0007-A", sale.getSaleId());
        assertSame(property, sale.getProperty());
        assertEquals("Residential", sale.getSaleType());
        assertEquals("000123", sale.getInstrumentNumber());
        assertEquals(2025, sale.getQualifiedSYear());
        assertEquals(new java.math.BigDecimal("125000.50"), sale.getSalePrice());
    }

    @Test
    void commitsPreviousRowAndRollsBackFailingRow() throws Exception {
        Path path = csv("property_id,assessed_value,building_only_value,extra_feature_value,land_value,total_value,year,message\n"
                + "12,100,100,,0,100,2026,first\n"
                + "12,invalid,100,,0,100,2026,second\n");

        assertThrows(IllegalArgumentException.class,
                () -> service.importAssessments(path, "county", "state"));

        var order = inOrder(transactionManager, entityManager);
        order.verify(transactionManager).getTransaction(any(TransactionDefinition.class));
        order.verify(entityManager).persist(any(Assessment.class));
        order.verify(entityManager).flush();
        order.verify(transactionManager).commit(any(TransactionStatus.class));
        order.verify(transactionManager).getTransaction(any(TransactionDefinition.class));
        order.verify(transactionManager).rollback(any(TransactionStatus.class));
        verify(entityManager, times(1)).persist(any());
    }

    @Test
    void preservesExistingWholeFileTransaction() throws Exception {
        org.springframework.transaction.support.TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            service.importAssessments(csv("property_id,assessed_value,building_only_value,extra_feature_value,land_value,total_value,year,message\n"
                    + "12,100,100,,0,100,2026,first\n"
                    + "12,200,200,,0,200,2026,second\n"), "county", "state");

            verifyNoInteractions(transactionManager);
            verify(entityManager, times(2)).persist(any(Assessment.class));
            verify(entityManager).flush();
        } finally {
            org.springframework.transaction.support.TransactionSynchronizationManager.clear();
        }
    }

    @Test
    void importsAddressUsingMappedProperty() throws Exception {
        Path path = csv("property_id,address,building_number,city,house_number_suffix,message,"
                + "street_name,street_number,street_prefix,street_suffix,street_suffix_direction,unit,zip\n"
                + "12, 123 Main St ,2, Baker ,A, , Main ,123,N,St,E, 4B ,00123\n");

        service.importAddresses(path, "county", "state");

        ArgumentCaptor<Address> captor = ArgumentCaptor.forClass(Address.class);
        verify(entityManager).persist(captor.capture());
        Address address = captor.getValue();
        assertSame(property, address.getProperty());
        assertNull(address.getId());
        assertEquals("123 Main St", address.getAddress());
        assertEquals(2, address.getBuildingNumber());
        assertEquals("Baker", address.getCity());
        assertEquals("A", address.getHouseNumberSuffix());
        assertNull(address.getMessage());
        assertEquals("Main", address.getStreetName());
        assertEquals(123, address.getStreetNumber());
        assertEquals("N", address.getStreetPrefix());
        assertEquals("St", address.getStreetSuffix());
        assertEquals("E", address.getStreetSuffixDirection());
        assertEquals("4B", address.getUnit());
        assertEquals("00123", address.getZip());
        verify(mappings).findBySourceCountyAndSourceStateAndSourcePropertyId("county", "state", 12L);
        verify(entityManager).flush();
    }

    private Path propertyCsv(long sourceId) throws Exception {
        return propertyCsv(sourceId, "", "");
    }

    /** properties.csv with one row; {@code extraColumns} and {@code extraValues} start with a comma when given. */
    private Path propertyCsv(long sourceId, String extraColumns, String extraValues) throws Exception {
        return csv("id,bathroom_count,bedroom_count,building_actual_area,building_base_area,"
                + "building_effective_area,building_gross_area,building_heated_area,dor_code,dor_description,"
                + "floor_count,folio,half_bathroom_count,lot_size,message,municipality,neighborhood,"
                + "neighborhood_description,parent_folio,primary_zone,primary_zone_description,"
                + "show_current_values_flag,status,subdivision,unit_count,year_built" + extraColumns + "\n"
                + " " + sourceId + " ,2.5,3,1500,1400,1450,1600,1300,01, Residential ,2, 001234 ,1,7500.5,"
                + " ,Baker,N1,North neighborhood,,R1,Residential zone,Y,ACTIVE,Oak Park,1,2005" + extraValues + "\n");
    }

    @Test
    void importsPropertyAndSourceMapping() throws Exception {
        Path path = propertyCsv(42L);
        service.importProperties(path, "county", "state");

        ArgumentCaptor<Object> persisted = ArgumentCaptor.forClass(Object.class);
        verify(entityManager, times(2)).persist(persisted.capture());
        Property imported = assertInstanceOf(Property.class, persisted.getAllValues().get(0));
        assertNull(imported.getId());
        assertEquals("001234", imported.getFolio());
        assertSame(county, imported.getCounty());
        assertEquals(new java.math.BigDecimal("2.5"), imported.getBathroomCount());
        assertEquals(new java.math.BigDecimal("3"), imported.getBedroomCount());
        assertEquals(new java.math.BigDecimal("1500"), imported.getBuildingActualArea());
        assertEquals(new java.math.BigDecimal("1400"), imported.getBuildingBaseArea());
        assertEquals(new java.math.BigDecimal("1450"), imported.getBuildingEffectiveArea());
        assertEquals(new java.math.BigDecimal("1600"), imported.getBuildingGrossArea());
        assertEquals(new java.math.BigDecimal("1300"), imported.getBuildingHeatedArea());
        assertEquals(new java.math.BigDecimal("2"), imported.getFloorCount());
        assertEquals(1.0, imported.getHalfBathroomCount());
        assertEquals(7500.5, imported.getLotSize());
        assertEquals("01", imported.getDorCode());
        assertEquals("Residential", imported.getDorDescription());
        assertNull(imported.getMessage());
        assertNull(imported.getParentFolio());
        assertEquals("Baker", imported.getMunicipality());
        assertEquals("N1", imported.getNeighborhood());
        assertEquals("North neighborhood", imported.getNeighborhoodDescription());
        assertEquals("R1", imported.getPrimaryZone());
        assertEquals("Residential zone", imported.getPrimaryZoneDescription());
        assertEquals("Y", imported.getShowCurrentValuesFlag());
        assertEquals("ACTIVE", imported.getStatus());
        assertEquals("Oak Park", imported.getSubdivision());
        assertEquals(1, imported.getUnitCount());
        assertEquals("2005", imported.getYearBuilt());

        PropertyImportMapping mapping = assertInstanceOf(PropertyImportMapping.class,
                persisted.getAllValues().get(1));
        assertEquals(42L, mapping.getSourcePropertyId());
        assertEquals("county", mapping.getSourceCounty());
        assertEquals("state", mapping.getSourceState());
        assertSame(imported, mapping.getGeozentraProperty());
        verify(mappings).findBySourceCountyAndSourceStateAndSourcePropertyId("county", "state", 42L);
        verify(entityManager).flush();
    }

    @Test
    void importsTheTownWhereTheCountyHasTowns() throws Exception {
        CountySubdivision hartford = new CountySubdivision();
        hartford.setId(42L);
        hartford.setName("Hartford");
        when(towns.hasTowns(1L)).thenReturn(true);
        when(towns.findTownByGeoid(1L, "0900337000")).thenReturn(Optional.of(hartford));
        CountySubdivision reference = new CountySubdivision();
        when(entityManager.getReference(CountySubdivision.class, 42L)).thenReturn(reference);

        service.importProperties(propertyCsv(42L, ",town_geoid", ",0900337000"), "county", "state");

        ArgumentCaptor<Object> persisted = ArgumentCaptor.forClass(Object.class);
        verify(entityManager, times(2)).persist(persisted.capture());
        Property imported = assertInstanceOf(Property.class, persisted.getAllValues().get(0));
        assertEquals("001234", imported.getFolio());
        assertSame(reference, imported.getCountySubdivision());
    }

    @Test
    void rejectsARowWithoutTownBeforeWritingIt() throws Exception {
        when(towns.hasTowns(1L)).thenReturn(true);

        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> service.importProperties(propertyCsv(42L), "county", "state"));

        com.geointelli.ai.property.service.exception.ImportRowRejectedException rejection = assertInstanceOf(
                com.geointelli.ai.property.service.exception.ImportRowRejectedException.class, error.getCause());
        assertEquals("TOWN_REQUIRED", rejection.getReason());
        verify(entityManager, never()).persist(any());
    }

    @Test
    void ignoresTownColumnsWhereTheCountyHasNoTowns() throws Exception {
        service.importProperties(propertyCsv(42L, ",town", ",Nowhere"), "county", "state");

        ArgumentCaptor<Object> persisted = ArgumentCaptor.forClass(Object.class);
        verify(entityManager, times(2)).persist(persisted.capture());
        assertNull(assertInstanceOf(Property.class, persisted.getAllValues().get(0)).getCountySubdivision());
        verify(towns).hasTowns(1L);
        verifyNoMoreInteractions(towns);
    }

    @Test
    void reusesExistingSourceMappingForImportedProperty() throws Exception {
        service.importProperties(propertyCsv(12L), "county", "state");
        ArgumentCaptor<Property> persisted = ArgumentCaptor.forClass(Property.class);
        verify(entityManager).persist(persisted.capture());
        Property imported = persisted.getValue();
        assertNotSame(property, imported);
        assertEquals("001234", imported.getFolio());
        assertEquals(new java.math.BigDecimal("2.5"), imported.getBathroomCount());
        assertSame(imported, existingMapping.getGeozentraProperty());
        assertEquals(12L, existingMapping.getSourcePropertyId());
        assertEquals("county", existingMapping.getSourceCounty());
        assertEquals("state", existingMapping.getSourceState());
        verify(entityManager, never()).persist(any(PropertyImportMapping.class));
        verify(entityManager).flush();
    }

    @Test
    void rejectsSourceMappingThatWouldMovePropertyToAnotherCounty() throws Exception {
        County otherCounty = new County();
        otherCounty.setId(99L);
        property.setCounty(otherCounty);
        assertThrows(IllegalArgumentException.class,
                () -> service.importProperties(csv("id\n12\n"), "county", "state"));
        assertSame(otherCounty, property.getCounty());
        verify(entityManager, never()).persist(any());
    }

    @Test
    void importsAssessmentUsingMappedProperty() throws Exception {
        service.importAssessments(csv("property_id,assessed_value,building_only_value,extra_feature_value,land_value,total_value,year,message\n"
                + "12,123.45,100,,23.45,123.45,2026, imported \n"), "county", "state");
        ArgumentCaptor<Assessment> captor = ArgumentCaptor.forClass(Assessment.class);
        verify(entityManager).persist(captor.capture());
        assertSame(property, captor.getValue().getProperty());
        assertEquals(new java.math.BigDecimal("123.45"), captor.getValue().getAssessedValue());
        assertNull(captor.getValue().getExtraFeatureValue());
        assertEquals("imported", captor.getValue().getMessage());
        verify(entityManager).flush();
    }

    private Path ownersCsv() throws Exception {
        Path path = directory.resolve("owners.csv");
        Files.writeString(path, "id,name,description,role,percentage_own,short_description,tenancy_cd,married_flag,message\n"
                + "1, Jane Doe , ,OWNER,50,short,JT,Y,\n"
                + "2,John Doe,,OWNER,50,short,JT,N,\n");
        return path;
    }

    private void assignOwnerIds() {
        doAnswer(invocation -> {
            Object entity = invocation.getArgument(0);
            if (entity instanceof Owner owner) {
                owner.setId("Jane Doe".equals(owner.getName()) ? 800L : 801L);
            }
            return null;
        }).when(entityManager).persist(any());
        when(entityManager.getReference(eq(Owner.class), anyLong())).thenAnswer(invocation -> {
            Owner owner = new Owner();
            owner.setId(invocation.getArgument(1));
            return owner;
        });
    }

    @Test
    void importsOwnersAndManyToManyLinksUsingIntermediateCsv() throws Exception {
        assignOwnerIds();
        Property other = new Property();
        other.setId(901L);
        PropertyImportMapping otherMapping = new PropertyImportMapping();
        otherMapping.setGeozentraProperty(other);
        when(mappings.findBySourceCountyAndSourceStateAndSourcePropertyId("county", "state", 13L))
                .thenReturn(Optional.of(otherMapping));
        Path links = csv("property_id,owner_id,created_at,updated_at\n"
                + "12,1,2026-08-31 15:15:57,2026-08-31 15:15:57\n"
                + "12,2,,\n13,1,,\n12,1,,\n");
        service.importOwners(ownersCsv(), links, "county", "state");
        ArgumentCaptor<Owner> owners = ArgumentCaptor.forClass(Owner.class);
        verify(entityManager, times(2)).persist(owners.capture());
        assertEquals("Jane Doe", owners.getAllValues().get(0).getName());
        assertNull(owners.getAllValues().get(0).getDescription());
        assertTrue(owners.getAllValues().get(0).getMarriedFlag());
        assertEquals(java.util.List.of(800L, 801L), property.getOwners().stream().map(Owner::getId).toList());
        assertEquals(java.util.List.of(800L), other.getOwners().stream().map(Owner::getId).toList());
    }

    @Test
    void importsFractionalOwnershipWithoutTruncation() throws Exception {
        assignOwnerIds();
        Path owners = directory.resolve("owners.csv");
        Files.writeString(owners, "id,name,description,role,percentage_own,short_description,tenancy_cd,married_flag,message\n"
                + "1,Jane Doe,,OWNER,33.33,short,JT,Y,\n");
        Path links = csv("property_id,owner_id\n12,1\n");

        service.importOwners(owners, links, "county", "state");

        ArgumentCaptor<Owner> captor = ArgumentCaptor.forClass(Owner.class);
        verify(entityManager).persist(captor.capture());
        assertEquals(new java.math.BigDecimal("33.33"), captor.getValue().getPercentageOwn());
    }

    @Test
    void rejectsOwnerMissingFromOwnersCsv() throws Exception {
        assignOwnerIds();
        Path owners = ownersCsv();
        Path links = csv("property_id,owner_id\n12,99\n");
        assertThrows(IllegalArgumentException.class,
                () -> service.importOwners(owners, links, "county", "state"));
        assertNull(property.getOwners());
    }

    @Test
    void rejectsDuplicateSourceOwnerId() throws Exception {
        assignOwnerIds();
        Path owners = ownersCsv();
        Files.writeString(owners, "1,Duplicate,,OWNER,50,short,JT,Y,\n", java.nio.file.StandardOpenOption.APPEND);
        Path links = csv("property_id,owner_id\n12,1\n");
        assertThrows(IllegalArgumentException.class,
                () -> service.importOwners(owners, links, "county", "state"));
        assertNull(property.getOwners());
    }

    @Test
    void keepsOwnerIdMappingAcrossBatches() throws Exception {
        assignOwnerIds();
        Path owners = directory.resolve("owners.csv");
        StringBuilder content = new StringBuilder("id,name,description,role,percentage_own,short_description,tenancy_cd,married_flag,message\n");
        for (int id = 1; id <= 501; id++) {
            content.append(id).append(",Jane Doe,,OWNER,50,short,JT,Y,\n");
        }
        Files.writeString(owners, content);
        service.importOwners(owners, csv("property_id,owner_id\n12,1\n"), "county", "state");
        verify(entityManager, times(502)).clear();
        verify(entityManager).getReference(Owner.class, 800L);
        assertEquals(800L, property.getOwners().get(0).getId());
    }

    @Test
    void resolvesSourceIdForPrediction() throws Exception {
        service.importPropertyValuePredictions(csv("property_id,predicted_price,predicted_price_low,predicted_price_high,last_sale_price,last_sale_date,confidence_score,prediction_date,model_version\n"
                + "12,100.50,,120,90,2025-01-01,85,2026-01-01,v1\n"), "county", "state");
        ArgumentCaptor<PropertyValuePrediction> captor = ArgumentCaptor.forClass(PropertyValuePrediction.class);
        verify(entityManager).persist(captor.capture());
        assertEquals(900L, captor.getValue().getPropertyId());
        assertEquals(new java.math.BigDecimal("100.50"), captor.getValue().getPredictedPrice());
        assertNull(captor.getValue().getPredictedPriceLow());
    }

    @Test
    void importsParcelGeometryAndAssignedId() throws Exception {
        service.importParcels(csv("property_id,id,folio,geom,lot_size\n"
                + "12,44,F,\"MULTIPOLYGON (((0 0, 1 0, 1 1, 0 0)))\",12.5\n"), "county", "state");
        ArgumentCaptor<Parcel> captor = ArgumentCaptor.forClass(Parcel.class);
        verify(entityManager).persist(captor.capture());
        assertEquals(44L, captor.getValue().getId());
        assertEquals(4326, captor.getValue().getGeom().getSRID());
        assertSame(property, captor.getValue().getProperty());
    }

    @Test
    void rejectsInvalidBooleanBeforePersisting() throws Exception {
        Path path = csv("id,name,description,role,percentage_own,short_description,tenancy_cd,married_flag,message\n"
                + "12,Jane,,OWNER,50,short,JT,invalid,\n");
        assertThrows(IllegalArgumentException.class,
                () -> service.importOwners(path, directory.resolve("links.csv"), "county", "state"));
        verify(entityManager, never()).persist(any());
    }

    @Test
    void importsBuildingsThenFillsYearBuiltFromThem() throws Exception {
        Query fill = mock(Query.class);
        when(entityManager.createNativeQuery(CsvImportServiceImpl.FILL_YEAR_BUILT_FROM_BUILDINGS)).thenReturn(fill);
        when(fill.executeUpdate()).thenReturn(1);

        service.importBuildings(csv("property_id,actual,actual_area,adjusted_base_price,building_no,depreciated_value,"
                + "effective,effective_area,gross_area,heated_area,improvement_model_desc,message,percent_comp,"
                + "percentage_good,replacement_cost_new,roll_year,seg_no,total_adjusted_points,traverse_points\n"
                + "12,1970,1407,,1,,1970,,,,Single Family Residential,,,,,2025,1,,\n"), "county", "state");

        ArgumentCaptor<Building> captor = ArgumentCaptor.forClass(Building.class);
        InOrder order = inOrder(entityManager, fill);
        order.verify(entityManager).persist(captor.capture());
        order.verify(entityManager).flush();
        order.verify(entityManager).createNativeQuery(CsvImportServiceImpl.FILL_YEAR_BUILT_FROM_BUILDINGS);
        order.verify(fill).executeUpdate();
        order.verify(entityManager).clear();
        assertEquals(1970, captor.getValue().getActual());
        assertSame(property, captor.getValue().getProperty());
    }

    @Test
    void rejectsUnmappedProperty() throws Exception {
        when(mappings.findBySourceCountyAndSourceStateAndSourcePropertyId(anyString(), anyString(), anyLong()))
                .thenReturn(Optional.empty());
        assertThrows(IllegalStateException.class,
                () -> service.importTaxes(csv("property_id\n12\n"), "county", "state"));
        verify(entityManager, never()).persist(any());
    }
}
