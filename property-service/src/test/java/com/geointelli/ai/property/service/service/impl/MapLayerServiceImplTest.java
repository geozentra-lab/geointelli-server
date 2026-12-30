package com.geointelli.ai.property.service.service.impl;

import com.geointelli.ai.property.service.dto.GeometryDTO;
import com.geointelli.ai.property.service.dto.MapLayerDTO;
import com.geointelli.ai.property.service.dto.MapLayerFeaturesDTO;
import com.geointelli.ai.property.service.dto.StateDTO;
import com.geointelli.ai.property.service.entity.Parcel;
import com.geointelli.ai.property.service.enums.MapLayer;
import com.geointelli.ai.property.service.exception.MapLayerNotFoundException;
import com.geointelli.ai.property.service.mapper.GeometryMapper;
import com.geointelli.ai.property.service.repository.ParcelRepository;
import com.geointelli.ai.property.service.repository.BoundaryLayerReader;
import com.geointelli.ai.property.service.repository.ReferenceLayerReader;
import com.geointelli.ai.property.service.service.LocationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.List;
import java.util.stream.LongStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;


@ExtendWith(MockitoExtension.class)
public class MapLayerServiceImplTest {

    @Mock
    ParcelRepository parcelRepository;

    @Mock
    GeometryMapper geometryMapper;

    @Mock
    BoundaryLayerReader boundaryLayerReader;

    @Mock
    LocationService locationService;

    @Mock
    ReferenceLayerReader referenceLayerReader;

    @Mock
    com.geointelli.ai.property.service.repository.MapOverlayLayerReader overlayLayerReader;

    @InjectMocks
    MapLayerServiceImpl mapLayerService;


    @Nested
    @DisplayName("getAvailableLayers Tests")
    class GetAvailableLayersTests {

        @BeforeEach
        void noPlacesLoaded() {
            lenient().when(boundaryLayerReader.summary(any())).thenReturn(new BoundaryLayerReader.LayerSummary(List.of(), 0, null));
        }

        @Test
        void whenParcelDataExists_thenReturnParcelsLayerWithMetadata() {
            //Arrange
            when(parcelRepository.findDistinctCountyNames())
                    .thenReturn(List.of("County1", "County2"));
            when(parcelRepository.countByGeomIsNotNull())
                    .thenReturn(100L);
            when(parcelRepository.findMaxUpdatedAt())
                    .thenReturn(LocalDateTime.of(2026, 10, 26, 12, 0));
            //Act
            List<MapLayerDTO> layers = mapLayerService.getAvailableLayers();

            //Assert
            assertEquals(1, layers.size());

            MapLayerDTO layer = layers.get(0);
            assertEquals(MapLayer.PARCELS.getId(), layer.id());
            assertEquals(MapLayer.PARCELS.getName(), layer.name());
            assertEquals(MapLayer.PARCELS.getType(), layer.type());
            assertEquals(MapLayer.PARCELS.getSource(), layer.source());
            assertEquals(List.of("County1", "County2"), layer.coverage());
            assertEquals(100L, layer.featureCount());
            assertEquals(LocalDateTime.of(2026, 10, 26, 12, 0), layer.lastUpdated());
        }


        @Test
        void whenNoParcelData_thenReturnParcelsLayerWithEmptyMetadata() {
            //Arrange
            when(parcelRepository.findDistinctCountyNames())
                    .thenReturn(List.of());
            when(parcelRepository.countByGeomIsNotNull())
                    .thenReturn(0L);
            when(parcelRepository.findMaxUpdatedAt())
                    .thenReturn(null);
            //Act
            List<MapLayerDTO> layers = mapLayerService.getAvailableLayers();

            //Assert
            assertEquals(1, layers.size());

            MapLayerDTO layer = layers.get(0);
            assertEquals(MapLayer.PARCELS.getId(), layer.id());
            assertTrue(layer.coverage().isEmpty());
            assertEquals(0L, layer.featureCount());
            assertNull(layer.lastUpdated());
        }

        @Test
        void whenParcelDataExistsInSeveralCounties_thenCoverageListsAllCounties() {
            //Arrange
            when(parcelRepository.findDistinctCountyNames())
                    .thenReturn(List.of("Broward", "Miami-Dade"));
            when(parcelRepository.countByGeomIsNotNull())
                    .thenReturn(250L);
            when(parcelRepository.findMaxUpdatedAt())
                    .thenReturn(LocalDateTime.of(2026, 10, 26, 12, 0));
            //Act
            List<MapLayerDTO> layers = mapLayerService.getAvailableLayers();

            //Assert
            assertEquals(List.of("Broward", "Miami-Dade"), layers.get(0).coverage());
        }

        @Test
        void whenGettingLayers_thenOnlySupportedLayersAreListed() {
            //Act
            List<MapLayerDTO> layers = mapLayerService.getAvailableLayers();

            //Assert
            List<String> ids = layers.stream().map(MapLayerDTO::id).toList();
            assertEquals(List.of(MapLayer.PARCELS.getId()), ids);
            assertTrue(ids.stream().noneMatch(id -> id.contains("risk") || id.contains("price")));
        }
    }

    @Nested
    @DisplayName("getLayerFeatures Tests")
    class GetLayerFeaturesTests {

        private static final String BBOX = "-80.3,25.7,-80.1,25.9";

        private Parcel parcel(long id) {
            Parcel parcel = new Parcel();
            parcel.setId(id);
            parcel.setFolio("folio-" + id);
            return parcel;
        }

        @Test
        void whenParcelsInBbox_thenReturnFeatures() {
            //Arrange
            GeometryDTO geometry = new GeometryDTO("MultiPolygon", List.of());
            when(parcelRepository.findFeaturesWithinBoundingBox(-80.3, 25.7, -80.1, 25.9, 501, null))
                    .thenReturn(List.of(parcel(1L), parcel(2L)));
            when(geometryMapper.toDTO(any())).thenReturn(geometry);

            //Act
            MapLayerFeaturesDTO result = mapLayerService.getLayerFeatures("parcels", BBOX, null);

            //Assert
            assertEquals(MapLayer.PARCELS.getId(), result.layerId());
            assertEquals(500, result.limit());
            assertEquals(2, result.count());
            assertFalse(result.truncated());
            assertEquals(1L, result.features().get(0).id());
            assertEquals("folio-1", result.features().get(0).folio());
            assertEquals(geometry, result.features().get(0).geometry());
        }

        @Test
        void whenMoreParcelsThanLimit_thenTruncateTo500() {
            //Arrange
            List<Parcel> parcels = LongStream.rangeClosed(1, 501).mapToObj(this::parcel).toList();
            when(parcelRepository.findFeaturesWithinBoundingBox(anyDouble(), anyDouble(), anyDouble(), anyDouble(), anyInt(), isNull()))
                    .thenReturn(parcels);

            //Act
            MapLayerFeaturesDTO result = mapLayerService.getLayerFeatures("parcels", BBOX, null);

            //Assert
            assertEquals(500, result.count());
            assertEquals(500, result.features().size());
            assertTrue(result.truncated());
        }

        @Test
        void whenNoParcelsInBbox_thenReturnEmptyFeatures() {
            //Arrange
            when(parcelRepository.findFeaturesWithinBoundingBox(anyDouble(), anyDouble(), anyDouble(), anyDouble(), anyInt(), isNull()))
                    .thenReturn(List.of());

            //Act
            MapLayerFeaturesDTO result = mapLayerService.getLayerFeatures("parcels", BBOX, null);

            //Assert
            assertEquals(0, result.count());
            assertTrue(result.features().isEmpty());
            assertFalse(result.truncated());
        }

        @Test
        void whenBboxHasSpaces_thenAccept() {
            //Act
            mapLayerService.getLayerFeatures("parcels", "-80.3, 25.7, -80.1, 25.9", null);

            //Assert
            verify(parcelRepository).findFeaturesWithinBoundingBox(-80.3, 25.7, -80.1, 25.9, 501, null);
        }

        @Test
        @DisplayName("When a state is given for parcels, then only the parcels of that state's properties are read (SCRUM-208)")
        void whenStateGiven_thenFilterParcelsByState() {
            //Arrange
            StateDTO florida = new StateDTO();
            florida.setId(12L);
            florida.setCode("FL");
            when(locationService.requireState("fl")).thenReturn(florida);
            when(parcelRepository.findFeaturesWithinBoundingBox(-80.3, 25.7, -80.1, 25.9, 501, 12L))
                    .thenReturn(List.of(parcel(1L)));

            //Act
            MapLayerFeaturesDTO result = mapLayerService.getLayerFeatures("parcels", BBOX, "fl", null, null);

            //Assert
            assertEquals(1, result.count());
            verify(parcelRepository).findFeaturesWithinBoundingBox(-80.3, 25.7, -80.1, 25.9, 501, 12L);
            verifyNoInteractions(boundaryLayerReader);
        }

        @Test
        @DisplayName("When the parcels state is blank, then every state is read")
        void whenStateBlank_thenNoStateFilter() {
            //Act
            mapLayerService.getLayerFeatures("parcels", BBOX, " ");

            //Assert
            verify(parcelRepository).findFeaturesWithinBoundingBox(-80.3, 25.7, -80.1, 25.9, 501, null);
            verifyNoInteractions(locationService);
        }

        @Test
        @DisplayName("When the parcels state is unknown, then 400 before the spatial query")
        void whenStateUnknown_thenThrowBadRequest() {
            //Arrange
            when(locationService.requireState("Atlantis")).thenThrow(new IllegalArgumentException("Unknown state: Atlantis"));

            //Act & Assert
            assertEquals("Unknown state: Atlantis", assertThrows(IllegalArgumentException.class,
                    () -> mapLayerService.getLayerFeatures("parcels", BBOX, "Atlantis")).getMessage());
            verifyNoInteractions(parcelRepository);
        }

        @ParameterizedTest
        @ValueSource(strings = {"risk", "price", "flood", "unknown", "PARCELS", "SCHOOLS"})
        void whenLayerNotSupported_thenThrowNotFound(String layerId) {
            //Act & Assert
            MapLayerNotFoundException ex = assertThrows(MapLayerNotFoundException.class,
                    () -> mapLayerService.getLayerFeatures(layerId, BBOX, null));
            assertEquals("Map layer not supported: " + layerId, ex.getMessage());
            verifyNoInteractions(parcelRepository);
        }

        @ParameterizedTest
        @ValueSource(strings = {
                "1,2,3",                     // 3 values
                "1,2,3,4,5",                 // 5 values
                "abc,25.7,-80.1,25.9",       // not a number
                ",25.7,-80.1,25.9",          // empty value
                "NaN,25.7,-80.1,25.9",       // NaN
                "-Infinity,25.7,-80.1,25.9", // infinity
                "-200,25.7,-80.1,25.9",      // longitude < -180
                "-80.3,25.7,200,25.9",       // longitude > 180
                "-80.3,-95,-80.1,25.9",      // latitude < -90
                "-80.3,25.7,-80.1,95",       // latitude > 90
                "-80.1,25.7,-80.3,25.9",     // minLng > maxLng
                "-80.3,25.9,-80.1,25.7",     // minLat > maxLat
                "-80.3,25.7,-80.3,25.9"      // minLng == maxLng
        })
        void whenBboxInvalid_thenThrowBadRequest(String bbox) {
            //Act & Assert
            assertThrows(IllegalArgumentException.class,
                    () -> mapLayerService.getLayerFeatures("parcels", bbox, null));
            verifyNoInteractions(parcelRepository);
        }
    }

    @Nested
    @DisplayName("Boundary layers in the catalogue (SCRUM-209)")
    class BoundaryCatalogueTests {

        @Test
        @DisplayName("When a boundary layer's migration is not applied, then it is not listed and its table is never "
                + "queried, so the catalogue still answers")
        void whenTableMissing_thenNotListedNorQueried() {
            //Act
            List<MapLayerDTO> layers = mapLayerService.getAvailableLayers();

            //Assert
            assertEquals(List.of(MapLayer.PARCELS.getId()), layers.stream().map(MapLayerDTO::id).toList());
            for (MapLayer boundary : MapLayer.BOUNDARY_LAYERS) verify(boundaryLayerReader).hasTable(boundary);
            verify(boundaryLayerReader, never()).summary(any());
        }

        @Test
        @DisplayName("When layers are loaded, then they follow parcels with their coverage, count and load time; an "
                + "empty or missing one is left out")
        void whenLoaded_thenListedAfterParcels() {
            //Arrange
            LocalDateTime loaded = LocalDateTime.of(2026, 12, 2, 11, 44);
            when(boundaryLayerReader.hasTable(MapLayer.CITIES)).thenReturn(true);
            when(boundaryLayerReader.hasTable(MapLayer.ZIPS)).thenReturn(true);
            when(boundaryLayerReader.summary(MapLayer.CITIES))
                    .thenReturn(new BoundaryLayerReader.LayerSummary(List.of("AZ", "FL"), 1423, loaded));
            when(boundaryLayerReader.summary(MapLayer.ZIPS))
                    .thenReturn(new BoundaryLayerReader.LayerSummary(List.of(), 0, null));

            //Act
            List<MapLayerDTO> layers = mapLayerService.getAvailableLayers();

            //Assert
            assertEquals(List.of("parcels", "cities"), layers.stream().map(MapLayerDTO::id).toList());
            MapLayerDTO cities = layers.get(1);
            assertEquals(MapLayer.CITIES.getName(), cities.name());
            assertEquals(MapLayer.CITIES.getSource(), cities.source());
            assertEquals(List.of("AZ", "FL"), cities.coverage());
            assertEquals(1423L, cities.featureCount());
            assertEquals(loaded, cities.lastUpdated());
            verify(boundaryLayerReader, never()).summary(MapLayer.NEIGHBORHOODS);
        }
    }

    @Nested
    @DisplayName("Boundary layer features (SCRUM-209)")
    class BoundaryFeaturesTests {

        private static final String MIAMI = "-80.3,25.7,-80.1,25.9";

        private BoundaryLayerReader.BoundaryRow row(long id) {
            return new BoundaryLayerReader.BoundaryRow(id, java.util.Map.of("name", "place-" + id),
                    new GeometryDTO("MultiPolygon", List.of()));
        }

        @Test
        @DisplayName("When the layer's migration is not applied, then an empty answer saying nothing is loaded, "
                + "without querying the table")
        void whenTableMissing_thenEmptyWithMessage() {
            //Act
            MapLayerFeaturesDTO result = mapLayerService.getLayerFeatures("zips", MIAMI, null, null, null);

            //Assert
            assertEquals("zips", result.layerId());
            assertEquals(0, result.count());
            assertTrue(result.features().isEmpty());
            assertFalse(result.truncated());
            assertEquals(List.of(), result.coverage());
            assertEquals("No zips data is loaded yet", result.message());
            verify(boundaryLayerReader).hasTable(MapLayer.ZIPS);
            verifyNoMoreInteractions(boundaryLayerReader);
            verifyNoInteractions(parcelRepository);
        }

        @Test
        @DisplayName("When features are in a small box, then exact outlines with properties, the resolved state "
                + "and the coverage")
        void whenFeatures_thenExactWithProperties() {
            //Arrange
            when(boundaryLayerReader.hasTable(MapLayer.CITIES)).thenReturn(true);
            when(boundaryLayerReader.stateCode("Florida")).thenReturn(java.util.Optional.of("FL"));
            when(boundaryLayerReader.stateOfCounty("12086")).thenReturn(java.util.Optional.of("FL"));
            when(boundaryLayerReader.findWithinBoundingBox(MapLayer.CITIES, -80.3, 25.7, -80.1, 25.9, "FL", "12086",
                    true, 0.0, 501)).thenReturn(List.of(row(522L), row(9L)));
            when(boundaryLayerReader.coverageIn(MapLayer.CITIES, -80.3, 25.7, -80.1, 25.9)).thenReturn(List.of("FL"));

            //Act
            MapLayerFeaturesDTO result = mapLayerService.getLayerFeatures("cities", MIAMI, " Florida ", "12086", true);

            //Assert
            assertEquals(2, result.count());
            assertEquals(500, result.limit());
            assertEquals(522L, result.features().get(0).id());
            assertNull(result.features().get(0).folio());
            assertEquals("place-522", result.features().get(0).properties().get("name"));
            assertEquals(List.of("FL"), result.coverage());
            assertNull(result.message());
        }

        @Test
        @DisplayName("When more than 500 features are in a wide box, then 500, truncated, outlines simplified by "
                + "span / 2000")
        void whenWideBox_thenSimplifiedAndTruncated() {
            //Arrange
            when(boundaryLayerReader.hasTable(MapLayer.ZIPS)).thenReturn(true);
            List<BoundaryLayerReader.BoundaryRow> rows = LongStream.rangeClosed(1, 501).mapToObj(this::row).toList();
            when(boundaryLayerReader.findWithinBoundingBox(eq(MapLayer.ZIPS), anyDouble(), anyDouble(), anyDouble(),
                    anyDouble(), isNull(), isNull(), isNull(), anyDouble(), eq(501))).thenReturn(rows);
            when(boundaryLayerReader.coverageIn(eq(MapLayer.ZIPS), anyDouble(), anyDouble(), anyDouble(), anyDouble()))
                    .thenReturn(List.of("FL"));

            //Act
            MapLayerFeaturesDTO result = mapLayerService.getLayerFeatures("zips", "-88,24,-80,31", null, null, null);

            //Assert
            assertEquals(500, result.count());
            assertTrue(result.truncated());
            org.mockito.ArgumentCaptor<Double> tolerance = org.mockito.ArgumentCaptor.forClass(Double.class);
            verify(boundaryLayerReader).findWithinBoundingBox(eq(MapLayer.ZIPS), anyDouble(), anyDouble(),
                    anyDouble(), anyDouble(), isNull(), isNull(), isNull(), tolerance.capture(), eq(501));
            assertEquals(8.0 / 2000, tolerance.getValue(), 1e-12);
        }

        @Test
        @DisplayName("When the box has no coverage, then the message names what the layer covers; with a state, only "
                + "that state's areas count")
        void whenNoCoverage_thenMessageNamesLoadedAreas() {
            //Arrange
            when(boundaryLayerReader.hasTable(MapLayer.NEIGHBORHOODS)).thenReturn(true);
            when(boundaryLayerReader.stateCode("az")).thenReturn(java.util.Optional.of("AZ"));
            when(boundaryLayerReader.findWithinBoundingBox(eq(MapLayer.NEIGHBORHOODS), anyDouble(), anyDouble(),
                    anyDouble(), anyDouble(), any(), isNull(), isNull(), anyDouble(), anyInt())).thenReturn(List.of());
            when(boundaryLayerReader.coverageIn(eq(MapLayer.NEIGHBORHOODS), anyDouble(), anyDouble(), anyDouble(),
                    anyDouble())).thenReturn(List.of(), List.of("City of Miami, FL"));
            when(boundaryLayerReader.summary(MapLayer.NEIGHBORHOODS)).thenReturn(new BoundaryLayerReader.LayerSummary(
                    List.of("City of Miami, FL", "City of Orlando, FL"), 229, LocalDateTime.of(2026, 12, 2, 12, 0)));

            //Act
            MapLayerFeaturesDTO hialeah = mapLayerService.getLayerFeatures("neighborhoods", MIAMI, null, null, null);
            MapLayerFeaturesDTO arizona = mapLayerService.getLayerFeatures("neighborhoods", MIAMI, "az", null, null);

            //Assert
            assertEquals(List.of(), hialeah.coverage());
            assertEquals("No neighborhoods data for this area; the layer covers City of Miami, FL; City of Orlando, FL",
                    hialeah.message());
            assertEquals(List.of(), arizona.coverage());
            assertEquals("No neighborhoods data for this area in AZ; the layer covers City of Miami, FL; "
                    + "City of Orlando, FL", arizona.message());
        }

        @Test
        @DisplayName("When nothing is loaded in the table, then the message says so")
        void whenTableEmpty_thenNotLoadedMessage() {
            //Arrange
            when(boundaryLayerReader.hasTable(MapLayer.CITIES)).thenReturn(true);
            when(boundaryLayerReader.summary(MapLayer.CITIES))
                    .thenReturn(new BoundaryLayerReader.LayerSummary(List.of(), 0, null));

            //Act
            MapLayerFeaturesDTO result = mapLayerService.getLayerFeatures("cities", MIAMI, null, null, null);

            //Assert
            assertEquals("No cities data is loaded yet", result.message());
        }

        @Test
        @DisplayName("When a filter is invalid, then 400 before any feature is read")
        void whenFilterInvalid_thenRefused() {
            //Arrange
            lenient().when(boundaryLayerReader.stateCode("Atlantis")).thenReturn(java.util.Optional.empty());
            lenient().when(boundaryLayerReader.stateCode("AZ")).thenReturn(java.util.Optional.of("AZ"));
            lenient().when(boundaryLayerReader.stateOfCounty("99999")).thenReturn(java.util.Optional.empty());
            lenient().when(boundaryLayerReader.stateOfCounty("12086")).thenReturn(java.util.Optional.of("FL"));

            //Act & Assert
            assertEquals("state must not be blank", assertThrows(IllegalArgumentException.class,
                    () -> mapLayerService.getLayerFeatures("cities", MIAMI, " ", null, null)).getMessage());
            assertEquals("Unknown state: Atlantis", assertThrows(IllegalArgumentException.class,
                    () -> mapLayerService.getLayerFeatures("cities", MIAMI, "Atlantis", null, null)).getMessage());
            assertThrows(IllegalArgumentException.class,
                    () -> mapLayerService.getLayerFeatures("cities", MIAMI, null, "1208", null));
            assertEquals("Unknown county: 99999", assertThrows(IllegalArgumentException.class,
                    () -> mapLayerService.getLayerFeatures("cities", MIAMI, null, "99999", null)).getMessage());
            assertEquals("county 12086 is not in the state AZ", assertThrows(IllegalArgumentException.class,
                    () -> mapLayerService.getLayerFeatures("zips", MIAMI, "AZ", "12086", null)).getMessage());
            assertEquals("incorporated filters the cities layer only", assertThrows(IllegalArgumentException.class,
                    () -> mapLayerService.getLayerFeatures("zips", MIAMI, null, null, true)).getMessage());
            String parcelsOnly = "county and incorporated are not supported for parcels: county filters the boundary, "
                    + "hazard, school and overlay layers, incorporated the cities layer";
            assertEquals(parcelsOnly, assertThrows(IllegalArgumentException.class,
                    () -> mapLayerService.getLayerFeatures("parcels", MIAMI, "FL", "12086", null)).getMessage());
            assertEquals(parcelsOnly, assertThrows(IllegalArgumentException.class,
                    () -> mapLayerService.getLayerFeatures("parcels", MIAMI, null, null, true)).getMessage());
            verifyNoInteractions(locationService);
            verify(boundaryLayerReader, never()).hasTable(any());
            verify(boundaryLayerReader, never()).findWithinBoundingBox(any(), anyDouble(), anyDouble(), anyDouble(),
                    anyDouble(), any(), any(), any(), anyDouble(), anyInt());
            verifyNoInteractions(parcelRepository);
        }
    }

    @Nested
    @DisplayName("Hazard and school layers (SCRUM-216)")
    class ReferenceLayerTests {

        private static final String MIAMI = "-80.3,25.7,-80.1,25.9";

        private BoundaryLayerReader.BoundaryRow row(long id) {
            return new BoundaryLayerReader.BoundaryRow(id, java.util.Map.of("zone", "AE", "sfha", true),
                    new GeometryDTO("MultiPolygon", List.of()));
        }

        @Test
        @DisplayName("When hazard and school layers are loaded, then they follow the boundary layers with their counties, "
                + "count and load time; an empty one is left out and a missing table is never queried")
        void whenLoaded_thenListedAfterBoundaries() {
            //Arrange
            LocalDateTime loaded = LocalDateTime.of(2026, 12, 5, 9, 30);
            when(referenceLayerReader.hasTable(MapLayer.FLOOD_ZONES)).thenReturn(true);
            when(referenceLayerReader.hasTable(MapLayer.HAZARD_RISK)).thenReturn(true);
            when(referenceLayerReader.summary(MapLayer.FLOOD_ZONES)).thenReturn(
                    new BoundaryLayerReader.LayerSummary(List.of("Miami-Dade, FL", "Orange, FL"), 61000, loaded));
            when(referenceLayerReader.summary(MapLayer.HAZARD_RISK))
                    .thenReturn(new BoundaryLayerReader.LayerSummary(List.of(), 0, null));

            //Act
            List<MapLayerDTO> layers = mapLayerService.getAvailableLayers();

            //Assert
            assertEquals(List.of("parcels", "flood-zones"), layers.stream().map(MapLayerDTO::id).toList());
            MapLayerDTO flood = layers.get(1);
            assertEquals(MapLayer.FLOOD_ZONES.getName(), flood.name());
            assertEquals("polygon", flood.type());
            assertEquals(MapLayer.FLOOD_ZONES.getSource(), flood.source());
            assertEquals(List.of("Miami-Dade, FL", "Orange, FL"), flood.coverage());
            assertEquals(61000L, flood.featureCount());
            assertEquals(loaded, flood.lastUpdated());
            verify(referenceLayerReader).hasTable(MapLayer.SCHOOLS);
            verify(referenceLayerReader, never()).summary(MapLayer.SCHOOLS);
            assertEquals("point", MapLayer.SCHOOLS.getType());
        }

        @Test
        @DisplayName("When the layer's tables are missing, then an empty answer saying nothing is loaded, without "
                + "querying them")
        void whenTableMissing_thenEmptyWithMessage() {
            //Act
            MapLayerFeaturesDTO result = mapLayerService.getLayerFeatures("schools", MIAMI, null, null, null);

            //Assert
            assertEquals("schools", result.layerId());
            assertEquals(0, result.count());
            assertTrue(result.features().isEmpty());
            assertEquals(List.of(), result.coverage());
            assertEquals("No schools data is loaded yet", result.message());
            verify(referenceLayerReader).hasTable(MapLayer.SCHOOLS);
            verifyNoMoreInteractions(referenceLayerReader);
            verifyNoInteractions(boundaryLayerReader, parcelRepository);
        }

        @Test
        @DisplayName("When flood zones are in a small box, then their properties, outlines simplified by span / 2000 "
                + "(about a pixel), the county filter checked and passed on, and the counties covered")
        void whenFloodZones_thenLightlySimplifiedWithProperties() {
            //Arrange
            when(boundaryLayerReader.stateOfCounty("12086")).thenReturn(java.util.Optional.of("FL"));
            when(referenceLayerReader.hasTable(MapLayer.FLOOD_ZONES)).thenReturn(true);
            when(referenceLayerReader.findWithinBoundingBox(eq(MapLayer.FLOOD_ZONES), eq(-80.3), eq(25.7), eq(-80.1),
                    eq(25.9), eq("12086"), anyDouble(), eq(501))).thenReturn(List.of(row(7L), row(3L)));
            when(referenceLayerReader.coverageIn(MapLayer.FLOOD_ZONES, -80.3, 25.7, -80.1, 25.9))
                    .thenReturn(List.of("Miami-Dade, FL"));

            //Act
            MapLayerFeaturesDTO result = mapLayerService.getLayerFeatures("flood-zones", MIAMI, null, " 12086 ", null);

            //Assert
            assertEquals("flood-zones", result.layerId());
            assertEquals(500, result.limit());
            assertEquals(2, result.count());
            assertFalse(result.truncated());
            assertEquals(7L, result.features().get(0).id());
            assertNull(result.features().get(0).folio());
            assertEquals("AE", result.features().get(0).properties().get("zone"));
            assertEquals(List.of("Miami-Dade, FL"), result.coverage());
            assertNull(result.message());
            org.mockito.ArgumentCaptor<Double> tolerance = org.mockito.ArgumentCaptor.forClass(Double.class);
            verify(referenceLayerReader).findWithinBoundingBox(eq(MapLayer.FLOOD_ZONES), anyDouble(), anyDouble(),
                    anyDouble(), anyDouble(), eq("12086"), tolerance.capture(), eq(501));
            assertEquals(0.2 / 2000, tolerance.getValue(), 1e-9);
            verify(referenceLayerReader, never()).summary(any());
        }

        @Test
        @DisplayName("When flood zones are asked in a box wider than 0.25 degrees, then no zone is read and the message "
                + "asks to zoom in, with the counties covered; tracts in the same box keep exact outlines")
        void whenFloodZonesInWideBox_thenZoomIn() {
            //Arrange
            String county = "-80.6,25.5,-80.1,25.9";
            when(referenceLayerReader.hasTable(any())).thenReturn(true);
            when(referenceLayerReader.coverageIn(any(), anyDouble(), anyDouble(), anyDouble(), anyDouble()))
                    .thenReturn(List.of("Miami-Dade, FL"));
            when(referenceLayerReader.findWithinBoundingBox(eq(MapLayer.HAZARD_RISK), anyDouble(), anyDouble(),
                    anyDouble(), anyDouble(), isNull(), eq(0.0), eq(501))).thenReturn(List.of(row(12086000100L)));

            //Act
            MapLayerFeaturesDTO flood = mapLayerService.getLayerFeatures("flood-zones", county, null, null, null);
            MapLayerFeaturesDTO tracts = mapLayerService.getLayerFeatures("hazard-risk", county, null, null, null);

            //Assert
            assertEquals(0, flood.count());
            assertTrue(flood.features().isEmpty());
            assertFalse(flood.truncated());
            assertEquals(List.of("Miami-Dade, FL"), flood.coverage());
            assertEquals("Zoom in to see flood zones: they are drawn in boxes up to 0.25 degrees wide", flood.message());
            verify(referenceLayerReader, never()).findWithinBoundingBox(eq(MapLayer.FLOOD_ZONES), anyDouble(),
                    anyDouble(), anyDouble(), anyDouble(), any(), anyDouble(), anyInt());
            assertEquals(1, tracts.count());
            assertNull(tracts.message());
        }

        @Test
        @DisplayName("When a box wider than 0.25 degrees reaches no loaded county, then the flood zone message says "
                + "where the layer is loaded rather than asking to zoom in")
        void whenFloodZonesInWideBoxWithoutCoverage_thenCoverageMessage() {
            //Arrange
            when(referenceLayerReader.hasTable(MapLayer.FLOOD_ZONES)).thenReturn(true);
            when(referenceLayerReader.coverageIn(eq(MapLayer.FLOOD_ZONES), anyDouble(), anyDouble(), anyDouble(),
                    anyDouble())).thenReturn(List.of());
            when(referenceLayerReader.summary(MapLayer.FLOOD_ZONES)).thenReturn(new BoundaryLayerReader.LayerSummary(
                    List.of("Miami-Dade, FL"), 61000, LocalDateTime.of(2026, 11, 19, 10, 48)));

            //Act
            MapLayerFeaturesDTO result = mapLayerService.getLayerFeatures("flood-zones", "-85,30,-84,31", null, null,
                    null);

            //Assert
            assertEquals(0, result.count());
            assertEquals("No flood-zones data for this area; the layer covers Miami-Dade, FL", result.message());
        }

        @Test
        @DisplayName("When more than 500 features are in a wide box, then 500, truncated, outlines simplified by "
                + "span / 2000")
        void whenWideBox_thenSimplifiedAndTruncated() {
            //Arrange
            when(referenceLayerReader.hasTable(MapLayer.HAZARD_RISK)).thenReturn(true);
            List<BoundaryLayerReader.BoundaryRow> rows = LongStream.rangeClosed(1, 501).mapToObj(this::row).toList();
            when(referenceLayerReader.findWithinBoundingBox(eq(MapLayer.HAZARD_RISK), anyDouble(), anyDouble(),
                    anyDouble(), anyDouble(), isNull(), anyDouble(), eq(501))).thenReturn(rows);
            when(referenceLayerReader.coverageIn(eq(MapLayer.HAZARD_RISK), anyDouble(), anyDouble(), anyDouble(),
                    anyDouble())).thenReturn(List.of("Miami-Dade, FL"));

            //Act
            MapLayerFeaturesDTO result = mapLayerService.getLayerFeatures("hazard-risk", "-88,24,-80,31", null, null,
                    null);

            //Assert
            assertEquals(500, result.count());
            assertEquals(500, result.features().size());
            assertTrue(result.truncated());
            org.mockito.ArgumentCaptor<Double> tolerance = org.mockito.ArgumentCaptor.forClass(Double.class);
            verify(referenceLayerReader).findWithinBoundingBox(eq(MapLayer.HAZARD_RISK), anyDouble(), anyDouble(),
                    anyDouble(), anyDouble(), isNull(), tolerance.capture(), eq(501));
            assertEquals(8.0 / 2000, tolerance.getValue(), 1e-12);
        }

        @Test
        @DisplayName("When the box reaches no loaded county, then the message names the counties the layer covers, or "
                + "says nothing is loaded")
        void whenNoCoverage_thenMessage() {
            //Arrange
            when(referenceLayerReader.hasTable(any())).thenReturn(true);
            when(referenceLayerReader.findWithinBoundingBox(any(), anyDouble(), anyDouble(), anyDouble(), anyDouble(),
                    isNull(), anyDouble(), anyInt())).thenReturn(List.of());
            when(referenceLayerReader.coverageIn(any(), anyDouble(), anyDouble(), anyDouble(), anyDouble()))
                    .thenReturn(List.of());
            when(referenceLayerReader.summary(MapLayer.SCHOOLS)).thenReturn(new BoundaryLayerReader.LayerSummary(
                    List.of("Alachua, FL", "Miami-Dade, FL"), 2114, LocalDateTime.of(2026, 11, 20, 8, 0)));
            when(referenceLayerReader.summary(MapLayer.FLOOD_ZONES))
                    .thenReturn(new BoundaryLayerReader.LayerSummary(List.of(), 0, null));

            //Act
            MapLayerFeaturesDTO atlanta = mapLayerService.getLayerFeatures("schools", "-84.5,33.6,-84.2,33.9", null,
                    null, null);
            MapLayerFeaturesDTO empty = mapLayerService.getLayerFeatures("flood-zones", MIAMI, null, null, null);

            //Assert
            assertEquals(0, atlanta.count());
            assertEquals(List.of(), atlanta.coverage());
            assertEquals("No schools data for this area; the layer covers Alachua, FL; Miami-Dade, FL", atlanta.message());
            assertEquals("No flood-zones data is loaded yet", empty.message());
        }

        @Test
        @DisplayName("When state, incorporated or an invalid county is given, then 400 before any feature is read")
        void whenFilterInvalid_thenRefused() {
            //Arrange
            lenient().when(boundaryLayerReader.stateOfCounty("99999")).thenReturn(java.util.Optional.empty());

            //Act & Assert
            assertEquals("state is not supported for the hazard-risk layer: filter by county (five-digit FIPS code)",
                    assertThrows(IllegalArgumentException.class,
                            () -> mapLayerService.getLayerFeatures("hazard-risk", MIAMI, "FL", null, null)).getMessage());
            assertEquals("incorporated filters the cities layer only", assertThrows(IllegalArgumentException.class,
                    () -> mapLayerService.getLayerFeatures("schools", MIAMI, null, null, false)).getMessage());
            assertEquals("county must be a five-digit county FIPS code, e.g. 12086",
                    assertThrows(IllegalArgumentException.class,
                            () -> mapLayerService.getLayerFeatures("flood-zones", MIAMI, null, "Miami-Dade", null))
                            .getMessage());
            assertEquals("Unknown county: 99999", assertThrows(IllegalArgumentException.class,
                    () -> mapLayerService.getLayerFeatures("flood-zones", MIAMI, null, "99999", null)).getMessage());
            assertThrows(IllegalArgumentException.class,
                    () -> mapLayerService.getLayerFeatures("schools", "1,2,3", null, null, null));
            verifyNoInteractions(referenceLayerReader, parcelRepository, locationService);
        }
    }

    @Nested
    @DisplayName("Map overlay layers: crime, building and development permits, transit")
    class OverlayLayerTests {

        private static final String MIAMI = "-80.3,25.7,-80.1,25.9";

        @Test
        @DisplayName("When an overlay is loaded, then it is listed from the overlay reader after the hazard and school "
                + "layers; an empty one is left out and a missing table is never queried")
        void whenLoaded_thenListedFromTheOverlayReader() {
            //Arrange
            LocalDateTime loaded = LocalDateTime.of(2026, 12, 20, 8, 0);
            when(referenceLayerReader.hasTable(MapLayer.FLOOD_ZONES)).thenReturn(true);
            when(referenceLayerReader.summary(MapLayer.FLOOD_ZONES)).thenReturn(
                    new BoundaryLayerReader.LayerSummary(List.of("Miami-Dade, FL"), 61000, loaded));
            List<MapLayer> withTable = List.of(MapLayer.CRIME, MapLayer.TRANSIT_STOPS);
            when(overlayLayerReader.hasTable(any())).thenAnswer(call -> withTable.contains(call.getArgument(0)));
            when(overlayLayerReader.summary(MapLayer.CRIME)).thenReturn(
                    new BoundaryLayerReader.LayerSummary(List.of("Miami-Dade, FL"), 2, loaded));
            when(overlayLayerReader.summary(MapLayer.TRANSIT_STOPS))
                    .thenReturn(new BoundaryLayerReader.LayerSummary(List.of(), 0, null));

            //Act
            List<MapLayerDTO> layers = mapLayerService.getAvailableLayers();

            //Assert
            assertEquals(List.of("parcels", "flood-zones", "crime"), layers.stream().map(MapLayerDTO::id).toList());
            MapLayerDTO crime = layers.get(2);
            assertEquals(MapLayer.CRIME.getName(), crime.name());
            assertEquals("polygon", crime.type());
            assertEquals(MapLayer.CRIME.getSource(), crime.source());
            assertEquals(List.of("Miami-Dade, FL"), crime.coverage());
            assertEquals(2L, crime.featureCount());
            assertEquals(loaded, crime.lastUpdated());
            for (MapLayer overlay : MapLayer.OVERLAY_LAYERS) {
                verify(overlayLayerReader).hasTable(overlay);
                verify(referenceLayerReader, never()).hasTable(overlay);
            }
            verify(overlayLayerReader, never()).summary(MapLayer.BUILDING_PERMITS);
        }

        @Test
        @DisplayName("When an overlay's features are asked, then the overlay reader answers with the county filter and "
                + "the hazard and school reader is never used")
        void whenFeatures_thenReadByTheOverlayReader() {
            //Arrange
            when(boundaryLayerReader.stateOfCounty("12086")).thenReturn(java.util.Optional.of("FL"));
            when(overlayLayerReader.hasTable(MapLayer.CRIME)).thenReturn(true);
            when(overlayLayerReader.findWithinBoundingBox(eq(MapLayer.CRIME), eq(-80.3), eq(25.7), eq(-80.1),
                    eq(25.9), eq("12086"), anyDouble(), eq(501))).thenReturn(List.of(
                    new BoundaryLayerReader.BoundaryRow(12086L, java.util.Map.of("level", "COUNTY"),
                            new GeometryDTO("MultiPolygon", List.of()))));
            when(overlayLayerReader.coverageIn(MapLayer.CRIME, -80.3, 25.7, -80.1, 25.9))
                    .thenReturn(List.of("Miami-Dade, FL"));

            //Act
            MapLayerFeaturesDTO result = mapLayerService.getLayerFeatures("crime", MIAMI, null, "12086", null);

            //Assert
            assertEquals("crime", result.layerId());
            assertEquals(1, result.count());
            assertEquals(12086L, result.features().get(0).id());
            assertEquals("COUNTY", result.features().get(0).properties().get("level"));
            assertEquals(List.of("Miami-Dade, FL"), result.coverage());
            assertNull(result.message());
            verifyNoInteractions(referenceLayerReader);
        }

        @Test
        @DisplayName("When an overlay's tables are missing, then nothing is read and the answer says so; state and "
                + "incorporated are refused like for the hazard layers")
        void whenTableMissingOrFilterInvalid_thenMessageOr400() {
            //Act
            MapLayerFeaturesDTO result = mapLayerService.getLayerFeatures("transit-routes", MIAMI, null, null, null);

            //Assert
            assertEquals(0, result.count());
            assertEquals("No transit-routes data is loaded yet", result.message());
            verify(overlayLayerReader).hasTable(MapLayer.TRANSIT_ROUTES);
            verifyNoMoreInteractions(overlayLayerReader);
            assertEquals("state is not supported for the building-permits layer: filter by county (five-digit FIPS "
                    + "code)", assertThrows(IllegalArgumentException.class,
                    () -> mapLayerService.getLayerFeatures("building-permits", MIAMI, "FL", null, null)).getMessage());
            assertEquals("incorporated filters the cities layer only", assertThrows(IllegalArgumentException.class,
                    () -> mapLayerService.getLayerFeatures("transit-stops", MIAMI, null, null, true)).getMessage());
            verifyNoInteractions(referenceLayerReader, parcelRepository, locationService);
        }
    }
}
