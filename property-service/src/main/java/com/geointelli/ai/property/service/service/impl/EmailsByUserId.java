package com.geointelli.ai.property.service.service.impl;

import java.util.Collection;
import java.util.Collections;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import com.geointelli.ai.property.service.entity.User;
import com.geointelli.ai.property.service.repository.UserRepository;

/**
 * Account e-mails of several users read in one query, so a page of admin rows names its applicants and deciding
 * admins without one query per row (SCRUM-239).
 */
final class EmailsByUserId {

    private EmailsByUserId() {
    }

    /**
     * Reads the e-mails of the given user ids with a single {@code findAllById}. Null ids are ignored; when no id is
     * left the repository is not called. Users without an e-mail and unknown ids are absent from the map.
     *
     * @return e-mail by user id; {@link #of(Map, Long)} reads it null-safely
     */
    static Map<Long, String> byId(UserRepository users, Collection<Long> ids) {
        Set<Long> wanted = ids.stream().filter(Objects::nonNull).collect(Collectors.toSet());
        if (wanted.isEmpty()) {
            return Collections.emptyMap();
        }
        return users.findAllById(wanted).stream()
            .filter(u -> u.getId() != null && u.getEmail() != null)
            .collect(Collectors.toMap(User::getId, User::getEmail, (a, b) -> a));
    }

    /** The e-mail of {@code id} in {@code emails}; null when {@code id} is null or has no e-mail. */
    static String of(Map<Long, String> emails, Long id) {
        return id == null ? null : emails.get(id);
    }
}
