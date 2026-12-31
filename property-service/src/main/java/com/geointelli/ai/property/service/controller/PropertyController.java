package com.geointelli.ai.property.service.controller;

import com.geointelli.ai.property.service.dto.*;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.geointelli.ai.property.service.entity.Property;
import com.geointelli.ai.property.service.mapper.PropertyMapper;
import com.geointelli.ai.property.service.dto.PropertyDTO;
import com.geointelli.ai.property.service.service.PropertyService;

import lombok.AllArgsConstructor;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ModelAttribute;
import jakarta.validation.Valid;
import com.geointelli.ai.property.service.service.PropertySearchService;
import com.geointelli.ai.property.service.service.PropertySearchMetadataService;
import com.geointelli.ai.property.service.dto.PropertyExtraFeaturesDTO;
import com.geointelli.ai.property.service.service.ExtraFeatureService;
import com.geointelli.ai.property.service.service.ValuationService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;


@RestController
@RequestMapping("/api/properties")
@AllArgsConstructor
public class PropertyController {
    private final PropertyService propertyService;
    private final PropertySearchService propertySearchService;
    private final ExtraFeatureService extraFeatureService;
    private final ValuationService valuationService;
    private final PropertySearchMetadataService searchMetadataService;

    /**
     * Reads the monthly model estimate, display explanations and separate supporting comparables.
     *
     * @param id positive internal property ID
     * @return 200 with stored output or unsupported/not_modelled; 400 for an invalid ID; 404 for a missing property
     */
    @GetMapping("/id/{id}/valuation")
    @Operation(summary = "Read an explainable ZentraValue estimate", description = "Reads stored monthly model output; "
        + "no value, range or factor is recalculated. All monetary amounts are USD. Limited results include reason "
        + "messages as caveats. Unsupported results expose only status, reasons and available method metadata. "
        + "A property without a prediction returns unsupported/not_modelled with HTTP 200. "
        + "Factors overlap and must not be summed. Comparables are separately selected supporting evidence, "
        + "not transactions used to calculate this estimate. Forecast ranges are illustrative; 3/5-year values "
        + "are trend scenarios (sevenYears only on valuations published before the 5-year forecast replaced it). runId/inputHash reference retained Python scoring snapshots.")
    @ApiResponse(responseCode = "200", description = "Supported, limited or unsupported valuation")
    @ApiResponse(responseCode = "400", description = "Invalid property ID")
    @ApiResponse(responseCode = "404", description = "Property does not exist")
    public ResponseEntity<ValuationResponse> getValuation(@PathVariable Long id) {
        return ResponseEntity.ok(valuationService.getValuation(id));
    }

    @GetMapping("/search")
    @Operation(summary = "Search properties (Explore)", description = "Filters by place, characteristics and, with "
        + "minPrice/maxPrice (USD, inclusive), by the ZentraValue the platform shows: the stored estimate with status "
        + "supported or limited. Properties without an estimate, or with an unsupported one, are left out when a price "
        + "filter is given. minListPrice/maxListPrice (USD, inclusive), listingStatus (FOR_SALE, "
        + "PENDING, SOLD, OFF_MARKET, OTHER) and priceReduced=true filter by the current listing, the one the "
        + "listings page shows; a property without one never matches, and is returned once however many listings it "
        + "has. The total and the page use the same filters; see docs/property-search-total.md.")
    @ApiResponse(responseCode = "200", description = "One page of matching properties")
    @ApiResponse(responseCode = "400", description = "Invalid filter, e.g. a negative price, minPrice above maxPrice, "
        + "minListPrice above maxListPrice or an unknown listingStatus")
    public ResponseEntity<PropertySearchResponse> search(@Valid @ModelAttribute PropertySearchRequest request) {
        return ResponseEntity.ok(propertySearchService.search(request));
    }

    /**
     * SCRUM-262: the filters, ranges, sort options and paging that {@link #search} accepts, for the Explore controls.
     * Public like the search; built from the search's rules without reading any data.
     *
     * @return 200 with the catalogue, the same for every caller
     */
    @GetMapping("/search/metadata")
    @Operation(summary = "List the property-search filters and sort options", description = "Catalogue of the "
        + "query parameters GET /api/properties/search accepts: name, label, value type, unit, allowed values and "
        + "validation bounds of each filter; min/max pairs (both ends inclusive); accepted sortBy values and "
        + "directions; default and maximum page size. ZentraValue (minPrice/maxPrice, the platform's estimate) and "
        + "the current listing's asking price (minListPrice/maxListPrice) are separate filters. Works without a "
        + "token, contains no user data and reads no property or listing data. A supported filter does not mean "
        + "every area has data for it.")
    @ApiResponse(responseCode = "200", description = "The search catalogue")
    public ResponseEntity<PropertySearchMetadataDTO> searchMetadata() {
        return ResponseEntity.ok(searchMetadataService.metadata());
    }

    @GetMapping("/external/{folio}")
    public ResponseEntity<PropertyDTO> getPropertyByFolioAPI(@PathVariable String folio) {
        PropertyDTO property = propertyService.getByFolioAPI(folio);
        if (property == null) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok(property);
    }

    @GetMapping("/{folio}")
    @Operation(summary = "Read a property by parcel number (folio)", description = "A folio is unique per county, "
        + "except where the county assesses property by town (Connecticut: the county is the planning region and "
        + "two towns may use the same folio). There, give subdivisionId (the town). Without it, the property is "
        + "returned when only one town uses the folio, otherwise 409 lists the towns to choose from. Counties "
        + "without towns (Florida, Arizona) need no subdivisionId. sales holds the qualified (real market) sales "
        + "only, newest first.")
    @ApiResponse(responseCode = "200", description = "The property")
    @ApiResponse(responseCode = "400", description = "countyId missing, or subdivisionId not a positive number")
    @ApiResponse(responseCode = "404", description = "No property with this folio in the county (and town)")
    @ApiResponse(responseCode = "409", description = "No subdivisionId, and the folio exists in several towns of "
        + "the county; the message lists them with their subdivisionId")
    public ResponseEntity<PropertyDTO> getPropertyByFolio(
            @PathVariable String folio,
            @RequestParam Long countyId,
            @Parameter(description = "Town (county_subdivisions.id) where the county has towns (Connecticut); "
                + "optional") @RequestParam(required = false) Long subdivisionId) {
        PropertyDTO property = propertyService.getByFolio(folio, countyId, subdivisionId);
        return ResponseEntity.ok(property);
    }
  
    @GetMapping("/id/{id}/extra-features")
    public ResponseEntity<PropertyExtraFeaturesDTO> getExtraFeatures(
            @PathVariable Long id,
            @RequestParam(required = false) Integer year,
            @RequestParam(defaultValue = "false") boolean history,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size) {
        return ResponseEntity.ok(extraFeatureService.getExtraFeatures(id, year, history, page, size));
    }

    /**
     * Returns property details by internal ID.
     *
     * @param id internal property ID
     * @return 200 with the property; 400 if the ID is invalid; 404 if not found
     */
    @GetMapping("/id/{id}")
    @Operation(summary = "Read a property by internal ID", description = "sales holds the qualified (real market) "
        + "sales only, newest first; non-qualified transfers and sales with an unknown code are left out.")
    @ApiResponse(responseCode = "200", description = "The property")
    @ApiResponse(responseCode = "400", description = "id is not a positive number")
    @ApiResponse(responseCode = "404", description = "No property with this ID")
    public ResponseEntity<PropertyDTO> getPropertyById(@PathVariable Long id) {
        PropertyDTO property = propertyService.getPropertyById(id);
        return ResponseEntity.ok(property);
    }

    /**
     * Returns a paginated list of the child properties of a parent property, ordered by ID.
     *
     * @param id        internal ID of the parent property
     * @param pageQuery page (default 0) and size (default 20, max 100)
     * @return 200 with a page of children (empty if the parent has none);
     *         400 if the ID or paging parameters are invalid; 404 if the parent does not exist
     */
    @GetMapping("/id/{id}/children")
    public ResponseEntity<PageResponse<ChildPropertyDTO>> getChildProperties(@PathVariable Long id, @Valid @ModelAttribute PageQuery pageQuery) {
        PageResponse<ChildPropertyDTO> children =
                propertyService.getChildPropertiesByParentId(id, pageQuery.getPage(), pageQuery.getSize());
        return ResponseEntity.ok(children);
    }
}
