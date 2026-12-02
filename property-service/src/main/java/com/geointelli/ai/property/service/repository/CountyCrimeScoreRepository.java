package com.geointelli.ai.property.service.repository;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import com.geointelli.ai.property.service.entity.CountyCrimeScore;

/** County crime scores (SCRUM-207), always read for one method version. */
public interface CountyCrimeScoreRepository extends JpaRepository<CountyCrimeScore, Long> {

    /** The score of one county; empty when the county has no published figure. */
    Optional<CountyCrimeScore> findByCounty_IdAndMethodVersion(Long countyId, String methodVersion);

    /** The scores of the counties of one state; a county without a published figure is absent. */
    List<CountyCrimeScore> findByCounty_State_IdAndMethodVersion(Long stateId, String methodVersion);
}
