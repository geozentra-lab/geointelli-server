package com.geointelli.ai.property.service.controller;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.geointelli.ai.property.service.service.PropertySearchMetadataService;
import com.geointelli.ai.property.service.advice.GlobalExceptionHandler;
import com.geointelli.ai.property.service.dto.PropertyDTO;
import com.geointelli.ai.property.service.exception.AmbiguousFolioException;
import com.geointelli.ai.property.service.repository.FolioTown;
import com.geointelli.ai.property.service.service.ExtraFeatureService;
import com.geointelli.ai.property.service.service.ParcelService;
import com.geointelli.ai.property.service.service.PropertySearchService;
import com.geointelli.ai.property.service.service.PropertyService;
import com.geointelli.ai.property.service.service.ValuationService;

/** SCRUM-226: the optional town of the two lookups by parcel number, and the 409 of an ambiguous folio. */
class FolioLookupControllerTest {

    private static final List<FolioTown> TOWNS =
            List.of(new FolioTown(42L, "Hartford"), new FolioTown(43L, "West Hartford"));

    private final PropertyService propertyService = mock(PropertyService.class);
    private final ParcelService parcelService = mock(ParcelService.class);
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.standaloneSetup(
                        new PropertyController(propertyService, mock(PropertySearchService.class),
                                mock(ExtraFeatureService.class), mock(ValuationService.class),
                                mock(PropertySearchMetadataService.class)),
                        new ParcelController(parcelService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void propertyLookupPassesTheTown() throws Exception {
        when(propertyService.getByFolio("100-1", 8L, 43L)).thenReturn(new PropertyDTO());

        mvc.perform(get("/api/properties/100-1").param("countyId", "8").param("subdivisionId", "43"))
                .andExpect(status().isOk());
        verify(propertyService).getByFolio("100-1", 8L, 43L);
    }

    @Test
    void propertyLookupWithoutTownStaysAsBefore() throws Exception {
        when(propertyService.getByFolio("30-1234", 1L, null)).thenReturn(new PropertyDTO());

        mvc.perform(get("/api/properties/30-1234").param("countyId", "1"))
                .andExpect(status().isOk());
        verify(propertyService).getByFolio("30-1234", 1L, null);
    }

    @Test
    void ambiguousPropertyFolioIsA409ListingTheTowns() throws Exception {
        when(propertyService.getByFolio("100-1", 8L, null))
                .thenThrow(new AmbiguousFolioException("100-1", 8L, TOWNS));

        mvc.perform(get("/api/properties/100-1").param("countyId", "8"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.error").value("Conflict"))
                .andExpect(jsonPath("$.message").value("Folio 100-1 exists in several towns of county 8: "
                        + "Hartford (subdivisionId 42), West Hartford (subdivisionId 43). "
                        + "Add subdivisionId to choose the town."));
    }

    @Test
    void parcelLookupPassesTheTown() throws Exception {
        when(parcelService.getByFolio("100-1", 8L, 42L)).thenReturn(List.of());

        mvc.perform(get("/api/parcels/byfolio").param("folio", "100-1").param("countyId", "8")
                        .param("subdivisionId", "42"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));
        verify(parcelService).getByFolio("100-1", 8L, 42L);
    }

    @Test
    void ambiguousParcelFolioIsA409() throws Exception {
        when(parcelService.getByFolio("100-1", 8L, null)).thenThrow(new AmbiguousFolioException("100-1", 8L, TOWNS));

        mvc.perform(get("/api/parcels/byfolio").param("folio", "100-1").param("countyId", "8"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409));
    }

    @Test
    void townThatIsNotANumberIsA400() throws Exception {
        mvc.perform(get("/api/properties/100-1").param("countyId", "8").param("subdivisionId", "west"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("subdivisionId: invalid value"));
        mvc.perform(get("/api/parcels/byfolio").param("folio", "100-1").param("countyId", "8")
                        .param("subdivisionId", "west"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(propertyService, parcelService);
    }
}
