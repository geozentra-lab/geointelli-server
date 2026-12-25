package com.geointelli.ai.property.service.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import com.geointelli.ai.property.service.entity.User;
import com.geointelli.ai.property.service.repository.UserRepository;

/** E-mails of several users in one query (SCRUM-239). */
class EmailsByUserIdTest {

    private final UserRepository users = mock(UserRepository.class);

    @Test
    @DisplayName("One findAllById for the distinct non-null ids; users without e-mail and unknown ids are absent")
    void oneQueryForDistinctIds() {
        when(users.findAllById(any())).thenReturn(List.of(user(1L, "admin@test.invalid"), user(7L, null)));

        Map<Long, String> emails = EmailsByUserId.byId(users, Arrays.asList(1L, null, 7L, 1L, 404L));

        verify(users).findAllById(Set.of(1L, 7L, 404L));
        assertThat(emails).containsExactly(Map.entry(1L, "admin@test.invalid"));
        assertThat(EmailsByUserId.of(emails, 1L)).isEqualTo("admin@test.invalid");
        assertThat(EmailsByUserId.of(emails, 7L)).isNull();
        assertThat(EmailsByUserId.of(emails, 404L)).isNull();
        assertThat(EmailsByUserId.of(emails, null)).isNull();
    }

    @Test
    @DisplayName("No id left after dropping nulls: the repository is not called")
    void noIdsNoQuery() {
        Map<Long, String> emails = EmailsByUserId.byId(users, Arrays.asList(null, null));

        assertThat(emails).isEmpty();
        assertThat(EmailsByUserId.of(emails, null)).isNull();
        assertThat(EmailsByUserId.byId(users, List.of())).isEmpty();
        verifyNoInteractions(users);
    }

    private static User user(long id, String email) {
        User user = new User();
        user.setId(id);
        user.setEmail(email);
        return user;
    }
}
