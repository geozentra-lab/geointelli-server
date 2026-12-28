package com.geointelli.ai.property.service.service.impl;

import com.geointelli.ai.property.service.dto.MapFeatureDTO;
import com.geointelli.ai.property.service.dto.MapLayerDTO;
import com.geointelli.ai.property.service.dto.MapLayerFeaturesDTO;
import com.geointelli.ai.property.service.entity.Parcel;
import com.geointelli.ai.property.service.enums.MapLayer;
import com.geointelli.ai.property.service.exception.MapLayerNotFoundException;
import com.geointelli.ai.property.service.mapper.GeometryMapper;
import com.geointelli.ai.property.service.repository.ParcelRepository;
import com.geointelli.ai.property.service.repository.BoundaryLayerReader;
import com.geointelli.ai.property.service.repository.BoundaryLayerReader.BoundaryRow;
import com.geointelli.ai.property.service.repository.BoundaryLayerReader.LayerSummary;
import com.geointelli.ai.property.service.repository.CountyLayerReader;
import com.geointelli.ai.property.service.repository.MapOverlayLayerReader;
import com.geointelli.ai.property.service.repository.ReferenceLayerReader;
import com.geointelli.ai.property.service.service.LocationService;
import com.geointelli.ai.property.service.service.MapLayerService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

@Service
@RequiredArgsConstructor
public class MapLayerServiceImpl implements MapLayerService {

    private final ParcelRepository parcelRepository;
    private static final int FEATURE_LIMIT = 500;
    private static final Pattern COUNTY_FIPS = Pattern.compile("[0-9]{5}");

    private final GeometryMapper geometryMapper;
    private final LocationService locationService;
    private final BoundaryLayerReader boundaryLayerReader;
    private final ReferenceLayerReader referenceLayerReader;
    private final MapOverlayLayerReader overlayLayerReader;

    @Override
    public List<MapLayerDTO> getAvailableLayers() {
        MapLayerDTO parcelsLayer = new MapLayerDTO(
                MapLayer.PARCELS.getId(),
                MapLayer.PARCELS.getName(),
                MapLayer.PARCELS.getType(),
                MapLayer.PARCELS.getSource(),
                parcelRepository.findDistinctCountyNames(),
                parcelRepository.countByGeomIsNotNull(),
                parcelRepository.findMaxUpdatedAt());
        List<MapLayerDTO> layers = new ArrayList<>(List.of(parcelsLayer));
        for (MapLayer boundary : MapLayer.BOUNDARY_LAYERS) {
            // Before its migration a layer is simply not listed: the catalogue (and the parcels) must keep working
            if (!boundaryLayerReader.hasTable(boundary)) continue;
            LayerSummary loaded = boundaryLayerReader.summary(boundary);
            if (loaded.featureCount() > 0) {
                layers.add(new MapLayerDTO(boundary.getId(), boundary.getName(), boundary.getType(), boundary.getSource(),
                        loaded.coverage(), loaded.featureCount(), loaded.lastLoaded()));
            }
        }
        // Same rule for the hazard and school layers (SCRUM-216) and the map overlays (SCRUM-218): listed once their
        // tables exist and hold rows
        addLoaded(layers, MapLayer.REFERENCE_LAYERS, referenceLayerReader);
        addLoaded(layers, MapLayer.OVERLAY_LAYERS, overlayLayerReader);
        return layers;
    }

    private static void addLoaded(List<MapLayerDTO> layers, List<MapLayer> candidates, CountyLayerReader reader) {
        for (MapLayer layer : candidates) {
            if (!reader.hasTable(layer)) continue;
            LayerSummary loaded = reader.summary(layer);
            if (loaded.featureCount() > 0) {
                layers.add(new MapLayerDTO(layer.getId(), layer.getName(), layer.getType(), layer.getSource(),
                        loaded.coverage(), loaded.featureCount(), loaded.lastLoaded()));
            }
        }
    }

    @Override
    public MapLayerFeaturesDTO getLayerFeatures(String layerId, String bbox, String state) {
        return getLayerFeatures(layerId, bbox, state, null, null);
    }

    @Override
    public MapLayerFeaturesDTO getLayerFeatures(String layerId, String bbox, String state, String county,
                                                Boolean incorporated) {

        MapLayer layer = MapLayer.fromId(layerId)
                .orElseThrow(() -> new MapLayerNotFoundException("Map layer not supported: " + layerId));

        double[] coordinates = parseBbox(bbox);
        if (MapLayer.BOUNDARY_LAYERS.contains(layer)) {
            return boundaryFeatures(layer, coordinates, state, county, incorporated);
        }
        if (MapLayer.REFERENCE_LAYERS.contains(layer)) {
            return referenceFeatures(referenceLayerReader, layer, coordinates, state, county, incorporated);
        }
        if (MapLayer.OVERLAY_LAYERS.contains(layer)) {
            return referenceFeatures(overlayLayerReader, layer, coordinates, state, county, incorporated);
        }
        if (county != null || incorporated != null) {
            throw new IllegalArgumentException("county and incorporated are not supported for parcels: county filters "
                    + "the boundary, hazard, school and overlay layers, incorporated the cities layer");
        }
        // unknown state -> 400 before the spatial query runs
        Long stateId = state == null || state.isBlank() ? null : locationService.requireState(state).getId();

        List<Parcel> parcels = parcelRepository.findFeaturesWithinBoundingBox(coordinates[0], coordinates[1], coordinates[2], coordinates[3], FEATURE_LIMIT + 1, stateId);
        boolean truncated = parcels.size() > FEATURE_LIMIT;
        if (truncated) parcels = parcels.subList(0, FEATURE_LIMIT);

        List<MapFeatureDTO> features = parcels.stream()
                .map(parcel -> new MapFeatureDTO(
                        parcel.getId(),
                        parcel.getFolio(),
                        geometryMapper.toDTO(parcel.getGeom())))
                .toList();

        return new MapLayerFeaturesDTO(
                layer.getId(),
                FEATURE_LIMIT,
                features.size(),
                truncated,
                features
        );
    }

    /**
     * Features of a boundary layer (cities, zips, neighborhoods) in the box. The state and county are checked before the query: a
     * blank, unknown or malformed value, or a county outside the given state, is refused; incorporated applies to
     * cities only. Coverage is the loaded areas the box reaches (states, or cities for neighborhoods); when it is
     * empty, the message says the box is outside the layer's data and which areas the layer covers.
     */
    private MapLayerFeaturesDTO boundaryFeatures(MapLayer layer, double[] box, String state, String county,
                                                 Boolean incorporated) {
        if (incorporated != null && layer != MapLayer.CITIES) {
            throw new IllegalArgumentException("incorporated filters the cities layer only");
        }
        String stateCode = null;
        if (state != null) {
            if (state.isBlank()) throw new IllegalArgumentException("state must not be blank");
            stateCode = boundaryLayerReader.stateCode(state.trim())
                    .orElseThrow(() -> new IllegalArgumentException("Unknown state: " + state.trim()));
        }
        String countyFips = null;
        if (county != null) {
            countyFips = county.trim();
            String countyState = stateOfCounty(countyFips);
            if (stateCode != null && !stateCode.equalsIgnoreCase(countyState)) {
                throw new IllegalArgumentException("county " + countyFips + " is not in the state " + stateCode);
            }
        }

        int limit = BOUNDARY_FEATURE_LIMIT;
        if (!boundaryLayerReader.hasTable(layer)) {
            // Migration not applied: the same answer as a layer with nothing loaded, without querying the table
            return new MapLayerFeaturesDTO(layer.getId(), limit, 0, false, List.of(), List.of(), notLoaded(layer));
        }
        List<BoundaryRow> rows = boundaryLayerReader.findWithinBoundingBox(layer, box[0], box[1], box[2], box[3],
                stateCode, countyFips, incorporated, tolerance(box), limit + 1);
        boolean truncated = rows.size() > limit;
        if (truncated) rows = rows.subList(0, limit);
        List<MapFeatureDTO> features = rows.stream()
                .map(row -> new MapFeatureDTO(row.id(), null, row.geometry(), row.properties()))
                .toList();

        List<String> coverage = boundaryLayerReader.coverageIn(layer, box[0], box[1], box[2], box[3]);
        if (stateCode != null) {
            String code = stateCode.toUpperCase(Locale.ROOT);
            coverage = coverage.stream().filter(area -> area.equals(code) || area.endsWith(", " + code)).toList();
        }
        String message = null;
        if (coverage.isEmpty()) {
            List<String> loaded = boundaryLayerReader.summary(layer).coverage();
            message = loaded.isEmpty()
                    ? notLoaded(layer)
                    : "No " + layer.getId() + " data for this area"
                      + (stateCode == null ? "" : " in " + stateCode.toUpperCase(Locale.ROOT))
                      + "; the layer covers " + String.join("; ", loaded);
        }
        return new MapLayerFeaturesDTO(layer.getId(), limit, features.size(), truncated, features, coverage, message);
    }

    /**
     * Features of a hazard or school layer (flood-zones, hazard-risk, schools: SCRUM-216) in the box. These data are
     * loaded per county, so only the county filter applies: a state or incorporated filter is refused, and the county
     * is checked like for the boundary layers before the query. Tract outlines are simplified like boundary outlines;
     * flood zones are read only in a box of at most {@link MapLayerService#FLOOD_ZONES_MAX_SPAN_DEGREES} (a wider one
     * gets no feature and a message asking to zoom in) and always simplified by span /
     * {@link MapLayerService#SIMPLIFY_SPAN_DIVISOR}. Coverage is the loaded counties the box reaches, with the same
     * message as the boundary layers when it is empty. The map overlays of SCRUM-218 (crime, building-permits,
     * development-permits, transit-stops, transit-routes) follow the same rules, read by {@code reader}.
     */
    private MapLayerFeaturesDTO referenceFeatures(CountyLayerReader reader, MapLayer layer, double[] box, String state,
                                                  String county, Boolean incorporated) {
        if (state != null) {
            throw new IllegalArgumentException("state is not supported for the " + layer.getId()
                    + " layer: filter by county (five-digit FIPS code)");
        }
        if (incorporated != null) {
            throw new IllegalArgumentException("incorporated filters the cities layer only");
        }
        String countyFips = null;
        if (county != null) {
            countyFips = county.trim();
            stateOfCounty(countyFips);
        }

        int limit = BOUNDARY_FEATURE_LIMIT;
        if (!reader.hasTable(layer)) {
            // Migration not applied: the same answer as a layer with nothing loaded, without querying the tables
            return new MapLayerFeaturesDTO(layer.getId(), limit, 0, false, List.of(), List.of(), notLoaded(layer));
        }
        List<BoundaryRow> rows;
        String zoomIn = null;
        if (layer == MapLayer.FLOOD_ZONES && span(box) > FLOOD_ZONES_MAX_SPAN_DEGREES) {
            rows = List.of();
            zoomIn = "Zoom in to see flood zones: they are drawn in boxes up to " + FLOOD_ZONES_MAX_SPAN_DEGREES
                    + " degrees wide";
        } else {
            double tolerance = layer == MapLayer.FLOOD_ZONES ? span(box) / SIMPLIFY_SPAN_DIVISOR : tolerance(box);
            rows = reader.findWithinBoundingBox(layer, box[0], box[1], box[2], box[3], countyFips,
                    tolerance, limit + 1);
        }
        boolean truncated = rows.size() > limit;
        if (truncated) rows = rows.subList(0, limit);
        List<MapFeatureDTO> features = rows.stream()
                .map(row -> new MapFeatureDTO(row.id(), null, row.geometry(), row.properties()))
                .toList();

        List<String> coverage = reader.coverageIn(layer, box[0], box[1], box[2], box[3]);
        String message = zoomIn;
        if (coverage.isEmpty()) {
            List<String> loaded = reader.summary(layer).coverage();
            message = loaded.isEmpty()
                    ? notLoaded(layer)
                    : "No " + layer.getId() + " data for this area; the layer covers " + String.join("; ", loaded);
        }
        return new MapLayerFeaturesDTO(layer.getId(), limit, features.size(), truncated, features, coverage, message);
    }

    /**
     * The state of a county given by its five-digit FIPS code.
     *
     * @throws IllegalArgumentException (400) when the code is malformed or no county has it
     */
    private String stateOfCounty(String countyFips) {
        if (!COUNTY_FIPS.matcher(countyFips).matches()) {
            throw new IllegalArgumentException("county must be a five-digit county FIPS code, e.g. 12086");
        }
        return boundaryLayerReader.stateOfCounty(countyFips)
                .orElseThrow(() -> new IllegalArgumentException("Unknown county: " + countyFips));
    }

    /**
     * Exact outlines in a small box; a wider one simplifies them by its span divided by
     * {@link MapLayerService#SIMPLIFY_SPAN_DIVISOR}.
     */
    private static double tolerance(double[] box) {
        double span = span(box);
        return span <= EXACT_OUTLINE_MAX_SPAN_DEGREES ? 0 : span / SIMPLIFY_SPAN_DIVISOR;
    }

    /** The larger side of the box, in degrees. */
    private static double span(double[] box) {
        return Math.max(box[2] - box[0], box[3] - box[1]);
    }

    private static String notLoaded(MapLayer layer) {
        return "No " + layer.getId() + " data is loaded yet";
    }

    private double[] parseBbox(String bbox) {
        String[] parts = bbox.split(",", -1);
        if (parts.length != 4) {
            throw new IllegalArgumentException("bbox must have 4 values: minLng,minLat,maxLng,maxLat");
        }

        double[] coordinates = new double[4];
        for (int i = 0; i < 4; i++) {
            try {
                coordinates[i] = Double.parseDouble(parts[i].trim());
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("bbox values must be numbers");
            }
            if (!Double.isFinite(coordinates[i])) {
                throw new IllegalArgumentException("bbox values must be numbers");
            }
        }

        double minLng = coordinates[0];
        double minLat = coordinates[1];
        double maxLng = coordinates[2];
        double maxLat = coordinates[3];

        if (minLng < -180 || maxLng > 180 || minLat < -90 || maxLat > 90) {
            throw new IllegalArgumentException("bbox longitudes must be between -180 and 180 and latitudes between -90 and 90");
        }
        if (minLng >= maxLng || minLat >= maxLat) {
            throw new IllegalArgumentException("bbox must be ordered as minLng,minLat,maxLng,maxLat");
        }

        return coordinates;
    }
}
