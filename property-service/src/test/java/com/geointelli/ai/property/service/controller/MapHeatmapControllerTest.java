package com.geointelli.ai.property.service.controller;

import static org.hamcrest.Matchers.hasKey;
import static org.hamcrest.Matchers.not;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.web.servlet.MockMvc;

import com.geointelli.ai.property.service.dto.GeometryDTO;
import com.geointelli.ai.property.service.dto.MapHeatmapDTO;
import com.geointelli.ai.property.service.dto.MapHeatmapDTO.CountyDTO;
import com.geointelli.ai.property.service.dto.MapHeatmapDTO.MetricValueDTO;
import com.geointelli.ai.property.service.dto.MapHeatmapDTO.ZipFeatureDTO;
import com.geointelli.ai.property.service.service.MapHeatmapService;

/** The ZIP heatmap endpoint of SCRUM-215: parameters, JSON shape and 400 for a missing or bad county. */
@WebMvcTest(MapHeatmapController.class)
@AutoConfigureMockMvc(addFilters = false)
class MapHeatmapControllerTest {

    static MapHeatmapDTO heatmap() {
        MapHeatmapDTO heatmap = new MapHeatmapDTO();
        heatmap.setCounty(new CountyDTO("12086", "Miami-Dade", "FL"));
        heatmap.getSources().setMarket("REALTOR_COM_RESEARCH");
        ZipFeatureDTO zip = new ZipFeatureDTO();
        zip.setZcta("33139");
        zip.setGeometry(new GeometryDTO("MultiPolygon", List.of()));
        zip.setLabelPoint(new GeometryDTO("Point", List.of(-80.13, 25.78)));
        MetricValueDTO price = new MetricValueDTO();
        price.setValue(new BigDecimal("1050000"));
        price.setUnit("USD");
        price.setStatus(MapHeatmapDTO.STATUS_AVAILABLE);
        price.setSource("REALTOR_COM_RESEARCH");
        price.setPeriodStart(LocalDate.of(2026, 10, 1));
        price.setPeriodEnd(LocalDate.of(2026, 10, 31));
        MetricValueDTO rent = new MetricValueDTO();
        rent.setUnit("USD_PER_MONTH");
        rent.setStatus(MapHeatmapDTO.STATUS_NO_DATA);
        rent.setStatusReason("No median rent is imported");
        zip.getMetrics().put("price", price);
        zip.getMetrics().put("rent", rent);
        heatmap.getFeatures().add(zip);
        heatmap.setCount(1);
        return heatmap;
    }

    @Autowired
    MockMvc mockMvc;

    @MockBean
    MapHeatmapService service;

    @Test
    @DisplayName("200 with the county's ZIP areas; empty values leave out their null fields")
    void heatmapOfCounty() throws Exception {
        when(service.getHeatmap("12086", "realtor_com_research")).thenReturn(heatmap());

        mockMvc.perform(get("/api/map/heatmap").param("county", "12086").param("source", "realtor_com_research"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.county.name").value("Miami-Dade"))
                .andExpect(jsonPath("$.sources.market").value("REALTOR_COM_RESEARCH"))
                .andExpect(jsonPath("$.count").value(1))
                .andExpect(jsonPath("$.features[0].zcta").value("33139"))
                .andExpect(jsonPath("$.features[0].labelPoint.coordinates[0]").value(-80.13))
                .andExpect(jsonPath("$.features[0].metrics.price.value").value(1050000))
                .andExpect(jsonPath("$.features[0].metrics.price.periodStart").value("2026-10-01"))
                .andExpect(jsonPath("$.features[0].metrics.rent.status").value("NO_DATA"))
                .andExpect(jsonPath("$.features[0].metrics.rent", not(hasKey("value"))))
                .andExpect(jsonPath("$", not(hasKey("message"))));
    }

    @Test
    @DisplayName("Without source: the service chooses the provider")
    void withoutSource() throws Exception {
        when(service.getHeatmap("12086", null)).thenReturn(heatmap());

        mockMvc.perform(get("/api/map/heatmap").param("county", "12086")).andExpect(status().isOk());
        verify(service).getHeatmap("12086", null);
    }

    @Test
    @DisplayName("400 without county, before the service is called")
    void missingCounty() throws Exception {
        mockMvc.perform(get("/api/map/heatmap"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("county is required"));
        verifyNoInteractions(service);
    }

    @Test
    @DisplayName("400 with the service's message for a malformed or unknown county")
    void badCounty() throws Exception {
        when(service.getHeatmap("99999", null)).thenThrow(new IllegalArgumentException("Unknown county: 99999"));

        mockMvc.perform(get("/api/map/heatmap").param("county", "99999"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Unknown county: 99999"));
    }
}
