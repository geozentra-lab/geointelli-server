package com.geointelli.ai.property.service.service.impl;

import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import com.geointelli.ai.property.service.dto.FavoriteDTO;
import com.geointelli.ai.property.service.entity.Favorite;
import com.geointelli.ai.property.service.entity.Property;
import com.geointelli.ai.property.service.entity.User;
import com.geointelli.ai.property.service.exception.PropertyNotFoundException;
import com.geointelli.ai.property.service.mapper.FavoriteMapper;
import com.geointelli.ai.property.service.repository.FavoriteRepository;
import com.geointelli.ai.property.service.repository.PropertyRepository;
import com.geointelli.ai.property.service.service.CurrentUserService;
import com.geointelli.ai.property.service.service.FavoriteService;

import lombok.AllArgsConstructor;

@Service
@AllArgsConstructor
public class FavoriteServiceImpl implements FavoriteService {
    private final FavoriteRepository favoriteRepository;
    private final PropertyRepository propertyRepository;
    private final FavoriteMapper favoriteMapper;
    private final CurrentUserService currentUserService;

    /**
     * Adds the property to the caller's favorites. An unknown property answers 404 and a property that is already a
     * favorite answers 409, instead of an unexpected error.
     */
    @Override
    public FavoriteDTO addFavorite(Long propertyId){
        User currentUser = currentUserService.getCurrentUserEntity();
        Property property = propertyRepository.findById(propertyId).orElseThrow(() ->
                    new PropertyNotFoundException("Property not found"));
        if(favoriteRepository.existsByUserIdAndPropertyId(currentUser.getId(), propertyId)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Property is already a favorite");
        }

        Favorite favorite = new Favorite();
        favorite.setProperty(property);
        favorite.setUser(currentUser);
        return favoriteMapper.toDTO(favoriteRepository.save(favorite));
    }

    /** Removes the property from the caller's favorites; a property that is not a favorite answers 404. */
    @Override
    public void removeFavorite(Long propertyId) {
        User user = currentUserService.getCurrentUserEntity();
        Favorite favorite = favoriteRepository.findByUserIdAndPropertyId(user.getId() ,propertyId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Favorite not found"));
        favoriteRepository.delete(favorite);
    }
    
    /**
     * Whether the caller has favorited the property. A guest (SCRUM-212) has no favorites: false, without resolving
     * or creating an account and without reading the favorites. A signed-in caller gets the stored answer.
     */
    @Override
    @Transactional(readOnly = true)
    public boolean isFavorite(Long propertyId) {
        if (!currentUserService.isSignedIn()) {
            return false;
        }
        return favoriteRepository.existsByUserIdAndPropertyId(
            currentUserService.getCurrentUser().getId(),
            propertyId
        );
    }

    @Override
    @Transactional(readOnly = true)
    public List<FavoriteDTO> getMyFavorites() {
        return favoriteRepository.findByUserIdOrderByCreatedAtDesc(currentUserService.getCurrentUser().getId())
            .stream().map(favoriteMapper::toDTO).toList();
    }
}
