package com.geointelli.ai.property.service.service;

import java.util.List;
import java.util.Map;

import com.geointelli.ai.property.service.dto.ParcelDTO;
import com.geointelli.ai.property.service.entity.Parcel;

public interface ParcelService {

    /**
     * Parcels in the visible map area, at most 500.
     *
     * @param xmin west longitude of the box
     * @param ymin south latitude of the box
     * @param xmax east longitude of the box
     * @param ymax north latitude of the box
     * @param state optional state filter (SCRUM-208): two-letter code or name, any case; null or blank for every
     *              state. When given, only parcels of properties in that state are returned.
     * @return the parcels
     * @throws IllegalArgumentException (answered 400) when the state is unknown
     */
    public List<ParcelDTO> getParcelsWithinBoundingBox(double xmin,double ymin,double xmax,double ymax,String state);
    public Map<Long, Parcel> preloadParcels();
    public List<String> getAllFolios(Long countyId);
    public List<ParcelDTO> getByFolio(String folio, Long countyId);
}
