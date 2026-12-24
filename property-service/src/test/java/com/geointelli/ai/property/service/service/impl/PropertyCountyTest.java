package com.geointelli.ai.property.service.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import com.geointelli.ai.property.service.dto.PropertyDTO;
import com.geointelli.ai.property.service.entity.County;
import com.geointelli.ai.property.service.entity.Property;
import com.geointelli.ai.property.service.exception.AmbiguousFolioException;
import com.geointelli.ai.property.service.exception.PropertyNotFoundException;
import com.geointelli.ai.property.service.mapper.PropertyMapper;
import com.geointelli.ai.property.service.repository.FolioTown;
import com.geointelli.ai.property.service.repository.PropertyRepository;

@ExtendWith(MockitoExtension.class)
class PropertyCountyTest {
    @Mock PropertyRepository repository;
    @Mock PropertyMapper mapper;
    @InjectMocks PropertyServiceImpl service;

    @Test
    void sameFolioResolvesDifferentPropertiesByCounty() {
        Property first = property(1L, 10L);
        Property second = property(2L, 20L);
        PropertyDTO firstDto = new PropertyDTO();
        PropertyDTO secondDto = new PropertyDTO();
        when(repository.findAllByFolioAndCounty_Id("00123", 10L)).thenReturn(List.of(first));
        when(repository.findAllByFolioAndCounty_Id("00123", 20L)).thenReturn(List.of(second));
        when(mapper.toDTO(same(first))).thenReturn(firstDto);
        when(mapper.toDTO(same(second))).thenReturn(secondDto);
        assertSame(firstDto, service.getByFolio("00123", 10L, null));
        assertSame(secondDto, service.getByFolio("00123", 20L, null));
        // one match: the towns are never looked up (Florida and Arizona run the same single query as before)
        verify(repository, never()).findTownsOfFolio(any(), any());
    }

    @Test
    void saveOnlyReusesIdentityWithinTheSameCounty() {
        Property incoming = property(null, 20L);
        when(repository.findByFolioAndCounty_Id("00123", 20L)).thenReturn(Optional.empty());
        when(repository.save(incoming)).thenReturn(incoming);
        service.saveProperty(incoming);
        assertNull(incoming.getId());
        verify(repository, never()).findByFolioAndCounty_Id("00123", 10L);

        when(repository.findByFolioAndCounty_Id("00123", 20L)).thenReturn(Optional.of(property(2L, 20L)));
        service.saveProperty(incoming);
        assertEquals(2L, incoming.getId());
    }

    @Test
    void saveReusesIdentityOnlyWithinTheSameTown() {
        Property incoming = property(null, 8L);
        com.geointelli.ai.property.service.entity.CountySubdivision westHartford =
            new com.geointelli.ai.property.service.entity.CountySubdivision();
        westHartford.setId(43L);
        incoming.setCountySubdivision(westHartford);
        when(repository.findByFolioAndCounty_IdAndCountySubdivision_Id("00123", 8L, 43L))
            .thenReturn(Optional.of(property(7L, 8L)));
        when(repository.save(incoming)).thenReturn(incoming);

        service.saveProperty(incoming);

        assertEquals(7L, incoming.getId());
        // the property of another town with the same folio is never looked up
        verify(repository, never()).findByFolioAndCounty_Id(any(), any());
    }

    @Test
    void rejectsUnscopedLookupAndSave() {
        assertThrows(IllegalArgumentException.class, () -> service.getByFolio("00123", null, null));
        assertThrows(IllegalArgumentException.class, () -> service.saveProperty(new Property()));
        verifyNoInteractions(repository);
    }

    @Test
    void townPicksThePropertyOfThatTown() {
        Property westHartford = property(2L, 8L);
        PropertyDTO dto = new PropertyDTO();
        when(repository.findByFolioAndCounty_IdAndCountySubdivision_Id("00123", 8L, 43L))
            .thenReturn(Optional.of(westHartford));
        when(mapper.toDTO(same(westHartford))).thenReturn(dto);

        assertSame(dto, service.getByFolio("00123", 8L, 43L));
        verify(repository, never()).findAllByFolioAndCounty_Id(any(), any());
    }

    @Test
    void townWithoutThisFolioIsNotFound() {
        when(repository.findByFolioAndCounty_IdAndCountySubdivision_Id("00123", 8L, 44L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.getByFolio("00123", 8L, 44L))
            .isInstanceOf(PropertyNotFoundException.class)
            .hasMessage("No property found with folio: 00123 in town 44");
    }

    @Test
    void folioOfSeveralTownsWithoutTownIsAConflictNamingTheTowns() {
        when(repository.findAllByFolioAndCounty_Id("00123", 8L)).thenReturn(List.of(property(1L, 8L), property(2L, 8L)));
        when(repository.findTownsOfFolio("00123", 8L))
            .thenReturn(List.of(new FolioTown(42L, "Hartford"), new FolioTown(43L, "West Hartford")));

        assertThatThrownBy(() -> service.getByFolio("00123", 8L, null))
            .isInstanceOf(AmbiguousFolioException.class)
            .hasMessage("Folio 00123 exists in several towns of county 8: Hartford (subdivisionId 42), "
                + "West Hartford (subdivisionId 43). Add subdivisionId to choose the town.");
        verifyNoInteractions(mapper);
    }

    @Test
    void unknownFolioWithoutTownIsNotFound() {
        when(repository.findAllByFolioAndCounty_Id("00123", 8L)).thenReturn(List.of());

        assertThatThrownBy(() -> service.getByFolio("00123", 8L, null))
            .isInstanceOf(PropertyNotFoundException.class)
            .hasMessage("No property found with folio: 00123");
    }

    @Test
    void rejectsANonPositiveTown() {
        assertThatThrownBy(() -> service.getByFolio("00123", 8L, 0L))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("subdivisionId must be positive, got 0");
        verifyNoInteractions(repository);
    }

    @Test
    void conflictMessageNamesPropertiesWithoutTown() {
        AmbiguousFolioException error = new AmbiguousFolioException("7", 8L,
            List.of(new FolioTown(null, null), new FolioTown(42L, "Hartford")));

        assertThat(error.getMessage()).isEqualTo("Folio 7 exists in several towns of county 8: no town, "
            + "Hartford (subdivisionId 42). Add subdivisionId to choose the town.");
    }

    private Property property(Long id, Long countyId) {
        County county = new County();
        county.setId(countyId);
        Property property = new Property();
        property.setId(id);
        property.setFolio("00123");
        property.setCounty(county);
        return property;
    }
}
