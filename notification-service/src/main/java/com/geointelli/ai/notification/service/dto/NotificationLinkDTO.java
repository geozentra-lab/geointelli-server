package com.geointelli.ai.notification.service.dto;

import java.util.Map;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * Frontend page an account notice opens, kept in the notification's payload as {@code link}. Only a path inside the
 * app is accepted, never another site.
 *
 * @param path  route of the page, for example {@code /admin/realtor-licenses}
 * @param query query parameters of the page, for example {@code status=PENDING_REVIEW}; empty when none
 */
public record NotificationLinkDTO(
        @NotBlank @Size(max = 200) @Pattern(regexp = "/(?!/)[A-Za-z0-9/_-]*") String path,
        @NotNull @Size(max = 5) Map<@NotBlank @Size(max = 40) @Pattern(regexp = "[A-Za-z0-9_]+") String,
                @NotBlank @Size(max = 80) String> query) {
}
