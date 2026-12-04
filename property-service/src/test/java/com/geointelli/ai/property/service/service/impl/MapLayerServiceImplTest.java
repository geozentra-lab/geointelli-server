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
        @ValueSource(strings = {"risk", "price", "schools", "unknown", "PARCELS"})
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
            String parcelsOnly = "county and incorporated filter the boundary layers only (cities, zips, neighborhoods)";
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
}
