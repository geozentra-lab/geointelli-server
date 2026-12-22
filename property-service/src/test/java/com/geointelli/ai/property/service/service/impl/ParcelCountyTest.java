package com.geointelli.ai.property.service.service.impl;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import java.util.List;
import org.junit.jupiter.api.Test;
import com.geointelli.ai.property.service.dto.StateDTO;
import com.geointelli.ai.property.service.entity.Parcel;
import com.geointelli.ai.property.service.exception.AmbiguousFolioException;
import com.geointelli.ai.property.service.mapper.ParcelMapper;
import com.geointelli.ai.property.service.repository.FolioTown;
import com.geointelli.ai.property.service.repository.ParcelRepository;
import com.geointelli.ai.property.service.service.LocationService;

class ParcelCountyTest {
    private final ParcelRepository repository = mock(ParcelRepository.class);
    private final LocationService locationService = mock(LocationService.class);
    private final ParcelServiceImpl service = new ParcelServiceImpl(repository, mock(ParcelMapper.class),
            locationService);

    @Test
    void parcelLookupRequiresAndUsesCounty() {
        service.getByFolio("00123", 20L, null);
        verify(repository).findByFolioAndProperty_County_Id("00123", 20L);
        assertThrows(IllegalArgumentException.class, () -> service.getByFolio("00123", null, null));
        // no parcel or a single one cannot mix towns: no other query
        verifyNoMoreInteractions(repository);
    }

    @Test
    void parcelsOfOneTownAreReturnedWithoutTown() {
        when(repository.findByFolioAndProperty_County_Id("00123", 20L)).thenReturn(List.of(parcel(1L), parcel(2L)));
        when(repository.findTownsOfFolio("00123", 20L)).thenReturn(List.of(new FolioTown(null, null)));

        assertEquals(2, service.getByFolio("00123", 20L, null).size());
    }

    @Test
    void parcelsOfSeveralTownsAreNeverMixed() {
        when(repository.findByFolioAndProperty_County_Id("00123", 8L)).thenReturn(List.of(parcel(1L), parcel(2L)));
        when(repository.findTownsOfFolio("00123", 8L))
                .thenReturn(List.of(new FolioTown(42L, "Hartford"), new FolioTown(43L, "West Hartford")));

        AmbiguousFolioException error = assertThrows(AmbiguousFolioException.class,
                () -> service.getByFolio("00123", 8L, null));
        assertTrue(error.getMessage().contains("Hartford (subdivisionId 42), West Hartford (subdivisionId 43)"));
    }

    @Test
    void townReadsOnlyTheParcelsOfThatTown() {
        when(repository.findByFolioAndProperty_County_IdAndProperty_CountySubdivision_Id("00123", 8L, 43L))
                .thenReturn(List.of(parcel(1L), parcel(2L)));

        assertEquals(2, service.getByFolio("00123", 8L, 43L).size());
        verify(repository).findByFolioAndProperty_County_IdAndProperty_CountySubdivision_Id("00123", 8L, 43L);
        verifyNoMoreInteractions(repository);
    }

    @Test
    void rejectsANonPositiveTown() {
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> service.getByFolio("00123", 8L, -1L));
        assertEquals("subdivisionId must be positive, got -1", error.getMessage());
        verifyNoInteractions(repository);
    }

    private static Parcel parcel(Long id) {
        Parcel parcel = new Parcel();
        parcel.setId(id);
        parcel.setFolio("00123");
        return parcel;
    }

    @Test
    void preloadRetainsRowsWithRepeatedFolios() {
        Parcel first = new Parcel();
        first.setId(1L);
        first.setFolio("00123");
        Parcel second = new Parcel();
        second.setId(2L);
        second.setFolio("00123");
        when(repository.findAll()).thenReturn(List.of(first, second));
        var result = service.preloadParcels();
        assertSame(first, result.get(1L));
        assertSame(second, result.get(2L));
    }

    @Test
    void parcelsInViewFilterByStateOnlyWhenOneIsGiven() {
        StateDTO florida = new StateDTO();
        florida.setId(12L);
        when(locationService.requireState("fl")).thenReturn(florida);

        service.getParcelsWithinBoundingBox(-80.3, 25.7, -80.1, 25.9, null);
        service.getParcelsWithinBoundingBox(-80.3, 25.7, -80.1, 25.9, " ");
        service.getParcelsWithinBoundingBox(-80.3, 25.7, -80.1, 25.9, "fl");

        // no state and a blank state read every state; "fl" reads Florida's parcels only
        verify(repository, times(2)).findWithinBoundingBox(-80.3, 25.7, -80.1, 25.9, null);
        verify(repository).findWithinBoundingBox(-80.3, 25.7, -80.1, 25.9, 12L);
        verify(locationService).requireState("fl");
        verifyNoMoreInteractions(locationService);
    }

    @Test
    void parcelsInViewRefuseAnUnknownStateBeforeTheSpatialQuery() {
        when(locationService.requireState("ZZ")).thenThrow(new IllegalArgumentException("Unknown state: ZZ"));

        assertThrows(IllegalArgumentException.class,
                () -> service.getParcelsWithinBoundingBox(-80.3, 25.7, -80.1, 25.9, "ZZ"));
        verifyNoInteractions(repository);
    }
}
