package com.geointelli.ai.property.service.repository;

import java.time.LocalDate;

/**
 * The few license values the professionals list shows (SCRUM-240), read without the rest of the submission.
 *
 * @param id                    license submission ID, the newest winning a tie
 * @param userId                the realtor
 * @param licensingState        two-letter state code
 * @param licenseExpirationDate expiration date; null when the license has none
 * @param brokerageName         brokerage given with the license; null when none was given
 */
public record ValidRealtorLicense(Long id, Long userId, String licensingState, LocalDate licenseExpirationDate,
                                  String brokerageName) {}
