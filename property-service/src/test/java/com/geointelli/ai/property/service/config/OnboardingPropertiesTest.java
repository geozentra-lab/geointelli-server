package com.geointelli.ai.property.service.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;

/** Binding of onboarding.self-service-roles (SCRUM-204): every role waits for an admin unless it is listed. */
class OnboardingPropertiesTest {

    private static OnboardingProperties bind(Map<String, String> properties) {
        OnboardingProperties bound = new OnboardingProperties();
        new Binder(new MapConfigurationPropertySource(properties)).bind("onboarding", Bindable.ofInstance(bound));
        bound.validate();
        return bound;
    }

    /**
     * Binds as the application does on a server: the operating system environment ({@code variable=value}) above
     * application.yml's placeholder line, or without that line.
     */
    private static OnboardingProperties bindEnvironment(String variable, String value, boolean applicationYml) {
        StandardEnvironment environment = new StandardEnvironment();
        var sources = environment.getPropertySources();
        sources.remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
        sources.remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
        sources.addLast(new SystemEnvironmentPropertySource(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
            Map.of(variable, value)));
        if (applicationYml) {
            sources.addLast(new MapPropertySource("application.yml",
                Map.of("onboarding.self-service-roles", "${ONBOARDING_SELF_SERVICE_ROLES:}")));
        }
        OnboardingProperties bound = new OnboardingProperties();
        Binder.get(environment).bind("onboarding", Bindable.ofInstance(bound));
        bound.validate();
        return bound;
    }

    private static OnboardingProperties bindFromEnvironment(String value) {
        return bindEnvironment("ONBOARDING_SELF_SERVICE_ROLES", value, true);
    }

    @Test
    @DisplayName("Unset or empty (the application.yml default): no self-service role, admin approval for both")
    void adminApprovalByDefault() {
        for (OnboardingProperties properties : new OnboardingProperties[] {
            bind(Map.of()), bind(Map.of("onboarding.self-service-roles", ""))}) {
            assertThat(properties.getSelfServiceRoles()).isEmpty();
            assertThat(properties.isSelfService(ApplicationRoles.INVESTOR)).isFalse();
            assertThat(properties.isSelfService(ApplicationRoles.LENDER)).isFalse();
        }
    }

    @ParameterizedTest(name = "[{0}]")
    @ValueSource(strings = {"", " ", ",", " , ,"})
    @DisplayName("An empty or blank environment variable binds to an empty list, not to a list of one blank role")
    void blankEnvironmentVariableIsEmpty(String value) {
        OnboardingProperties properties = bindFromEnvironment(value);

        assertThat(properties.getSelfServiceRoles()).isEmpty();
        assertThat(properties.isSelfService("")).isFalse();
        assertThat(properties.isSelfService(ApplicationRoles.INVESTOR)).isFalse();
        assertThat(properties.isSelfService(ApplicationRoles.LENDER)).isFalse();
    }

    @Test
    @DisplayName("The environment variable is what turns instant grants on, and a typo stops the startup")
    void environmentVariableDecides() {
        assertThat(bindFromEnvironment("investor").getSelfServiceRoles()).containsExactly("investor");
        assertThat(bindFromEnvironment("Lender, investor").getSelfServiceRoles())
            .containsExactly("lender", "investor");
        assertThatThrownBy(() -> bindFromEnvironment("\"\"")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> bindFromEnvironment("investor,realtor")).isInstanceOf(IllegalStateException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"ONBOARDING_SELF_SERVICE_ROLES", "ONBOARDING_SELFSERVICEROLES"})
    @DisplayName("Without the application.yml line the environment still binds directly, under both spellings")
    void environmentBindsDirectly(String variable) {
        assertThat(bindEnvironment(variable, "lender", false).getSelfServiceRoles()).containsExactly("lender");
        assertThat(bindEnvironment(variable, "", false).getSelfServiceRoles()).isEmpty();
    }

    @Test
    @DisplayName("A comma-separated list turns instant grants back on, normalised")
    void listedRolesAreSelfService() {
        OnboardingProperties properties = bind(Map.of("onboarding.self-service-roles", " Investor ,lender"));

        assertThat(properties.getSelfServiceRoles()).containsExactly("investor", "lender");
        assertThat(properties.isSelfService(ApplicationRoles.LENDER)).isTrue();
    }
}
