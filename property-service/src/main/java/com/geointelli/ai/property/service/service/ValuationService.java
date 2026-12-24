package com.geointelli.ai.property.service.service;

import java.util.List;

import com.geointelli.ai.property.service.dto.ValuationResponse;
import com.geointelli.ai.property.service.dto.ComparableResponse;
import com.geointelli.ai.property.service.entity.PropertyValuePrediction;

/** Reads and explains monthly model results without recalculating or adjusting them. */
public interface ValuationService {
    /**
     * The status a stored prediction is shown with, and the reasons shown with it.
     *
     * @param status  supported, limited or unsupported
     * @param reasons the stored reason codes with their messages; for an unsupported result also no_estimate
     *                (and the raw stored status when it is not a known one)
     */
    record DisplayStatus(String status, List<ValuationResponse.Reason> reasons) {
        /** Supported or limited: only then may the estimate and the other model output be shown. */
        public boolean estimateShown() {
            return !"unsupported".equals(status);
        }
    }

    /**
     * Returns the stored valuation with display rules and separately labelled supporting sales.
     *
     * @param propertyId positive internal property ID
     * @return supported/limited output, or unsupported with reasons when no model result is available
     * @throws IllegalArgumentException if the ID is not positive
     * @throws com.geointelli.ai.property.service.exception.PropertyNotFoundException if the property does not exist
     */
    ValuationResponse getValuation(Long propertyId);

    /**
     * Returns the same stored valuation as {@link #getValuation(Long)} without searching supporting comparable
     * sales, for callers that use only the figures (status, estimate, method and reasons), such as the lender
     * collateral analysis. The comparable search is the slow part of a valuation read; in the result,
     * {@code evidence.comparables} is null.
     *
     * @param propertyId positive internal property ID
     * @return supported/limited output, or unsupported with reasons when no model result is available
     * @throws IllegalArgumentException if the ID is not positive
     * @throws com.geointelli.ai.property.service.exception.PropertyNotFoundException if the property does not exist
     */
    ValuationResponse getValuationWithoutComparables(Long propertyId);

    /**
     * Formats an archived model output without consulting current property facts or live comparables.
     *
     * @param snapshot frozen prediction fields reconstructed from history, not today's prediction row
     * @param supportingComparables comparables archived with that version, or null if none were retained
     * @return historical display with the same status and suppression rules as the current valuation
     * @throws IllegalArgumentException if the snapshot or its property ID is missing/invalid
     */
    ValuationResponse explainSnapshot(PropertyValuePrediction snapshot, ComparableResponse supportingComparables);

    /**
     * Applies the status rule of every valuation read to a stored prediction: a missing or unknown stored status,
     * or a missing predicted price, makes it unsupported. Callers that pass stored predictions on by another route
     * use it, so they never report a status, or show a value, that the valuation endpoint does not.
     *
     * @param prediction a stored prediction
     * @return the status and reasons {@link #getValuation(Long)} reports for it
     */
    DisplayStatus displayStatus(PropertyValuePrediction prediction);
}
