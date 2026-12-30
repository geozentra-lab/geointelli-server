package com.geointelli.ai.property.service.controller;

import com.geointelli.ai.property.service.dto.MapLayerDTO;
import com.geointelli.ai.property.service.dto.MapLayerFeaturesDTO;
import com.geointelli.ai.property.service.service.MapLayerService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/map")
@RequiredArgsConstructor
public class MapLayerController {

    private final MapLayerService mapLayerService;

    /**
     * Lists the map layers supported by the platform.
     *
     * @return 200 with the available layers and their source, coverage and freshness
     */
    @GetMapping("/layers")
    public ResponseEntity<List<MapLayerDTO>> getMapLayers() {
        List<MapLayerDTO> mapLayers = mapLayerService.getAvailableLayers();
        return ResponseEntity.ok(mapLayers);
    }


    /**
     * Returns the features of a supported map layer within a bounding box.
     *
     * @param layerId      catalog layer identifier: {@code parcels}, {@code cities}, {@code zips}, {@code neighborhoods},
     *                     (SCRUM-216) {@code flood-zones}, {@code hazard-risk} or {@code schools}, or the overlays
     *                     {@code crime}, {@code building-permits}, {@code development-permits}, {@code transit-stops}
     *                     or {@code transit-routes}
     * @param bbox         bounding box as {@code minLng,minLat,maxLng,maxLat}
     * @param state        optional: state code or name, e.g. {@code FL}; for {@code parcels} (SCRUM-208) only the
     *                     parcels of properties in that state; refused for the hazard, school and overlay layers
     * @param county       boundary, hazard, school and overlay layers, optional: five-digit county FIPS code, e.g.
     *                     {@code 12086}
     * @param incorporated cities only, optional: {@code true} for municipalities, {@code false} for CDPs
     * @return 200 with at most 500 features (boundary layers: with the coverage of the box, and a message when the box is
     *         outside the loaded states; hazard and school layers: the same with the loaded counties); 400 if the bbox
     *         is missing or invalid, a filter is invalid or unknown, {@code county} or {@code incorporated} is given for
     *         parcels, or {@code state} or {@code incorporated} for a hazard or school layer; 404 if the layer is
     *         unknown or not supported
     */
    @GetMapping("/layers/{layerId}/features")
    public ResponseEntity<MapLayerFeaturesDTO> getLayerFeatures(@PathVariable String layerId, @RequestParam String bbox,
                                                                @RequestParam(required = false) String state,
                                                                @RequestParam(required = false) String county,
                                                                @RequestParam(required = false) Boolean incorporated) {
        MapLayerFeaturesDTO layerFeatures = mapLayerService.getLayerFeatures(layerId, bbox, state, county, incorporated);
        return ResponseEntity.ok(layerFeatures);
    }
}
