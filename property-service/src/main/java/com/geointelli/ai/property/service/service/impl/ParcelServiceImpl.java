package com.geointelli.ai.property.service.service.impl;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;

import com.geointelli.ai.property.service.dto.ParcelDTO;
import com.geointelli.ai.property.service.entity.Parcel;
import com.geointelli.ai.property.service.exception.AmbiguousFolioException;
import com.geointelli.ai.property.service.repository.FolioTown;
import com.geointelli.ai.property.service.mapper.ParcelMapper;
import com.geointelli.ai.property.service.repository.ParcelRepository;
import com.geointelli.ai.property.service.service.LocationService;
import com.geointelli.ai.property.service.service.ParcelService;

import lombok.AllArgsConstructor;
import lombok.Data;

@Service
@Data
@AllArgsConstructor
public class ParcelServiceImpl implements ParcelService {
    private final ParcelRepository parcelRepository;
    private final ParcelMapper parcelMapper;
    private final LocationService locationService;

    @Override
    public List<ParcelDTO> getParcelsWithinBoundingBox(double xmin,double ymin,double xmax,double ymax,String state){
        // unknown state -> 400 before the spatial query runs
        Long stateId = state == null || state.isBlank() ? null : locationService.requireState(state).getId();
        List<Parcel> parcels = parcelRepository.findWithinBoundingBox(xmin,ymin,xmax,ymax,stateId);
        return parcels.stream().map(parcel -> parcelMapper.toDTO(parcel)).collect(Collectors.toList());
    }

    @Override
    public Map<Long, Parcel> preloadParcels() {
        return parcelRepository.findAll().stream()
                .collect(Collectors.toMap(Parcel::getId, Function.identity()));
    }

    @Override
    public List<String> getAllFolios(Long countyId) {
        return parcelRepository.findAllFolios(countyId);
    }

    @Override
    public List<ParcelDTO> getByFolio(String folio, Long countyId, Long subdivisionId) {
        if (countyId == null) {
            throw new IllegalArgumentException("countyId is required for folio lookup");
        }
        if (subdivisionId != null && subdivisionId < 1) {
            throw new IllegalArgumentException("subdivisionId must be positive, got " + subdivisionId);
        }
        List<Parcel> parcels = subdivisionId != null
            ? parcelRepository.findByFolioAndProperty_County_IdAndProperty_CountySubdivision_Id(folio, countyId,
                subdivisionId)
            : parcelRepository.findByFolioAndProperty_County_Id(folio, countyId);
        // Without a town, two parcels or more may come from different towns (Connecticut): never mix them.
        if (subdivisionId == null && parcels.size() > 1) {
            List<FolioTown> towns = parcelRepository.findTownsOfFolio(folio, countyId);
            if (towns.size() > 1) {
                throw new AmbiguousFolioException(folio, countyId, towns);
            }
        }
        return parcels.stream().map(parcel -> parcelMapper.toDTO(parcel)).toList();
    }
}
