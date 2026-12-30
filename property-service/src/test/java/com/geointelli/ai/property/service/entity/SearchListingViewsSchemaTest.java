package com.geointelli.ai.property.service.entity;

import static org.assertj.core.api.Assertions.assertThat;

import org.hibernate.SessionFactory;
import org.hibernate.boot.MetadataSources;
import org.hibernate.boot.registry.StandardServiceRegistry;
import org.hibernate.boot.registry.StandardServiceRegistryBuilder;
import org.hibernate.cfg.AvailableSettings;
import org.junit.jupiter.api.Test;

/**
 * The read-only listing views of the property search are never checked against the schema, so the application starts
 * on a database where the listing migrations (V66, V70, V72) are not applied yet. Hibernate is started with schema
 * validation, as the application is, on an empty database that has none of the listing tables.
 */
class SearchListingViewsSchemaTest {

    @Test
    void theListingViewsNeedNoListingTableAtStartup() {
        StandardServiceRegistry registry = new StandardServiceRegistryBuilder()
            .applySetting(AvailableSettings.JAKARTA_JDBC_URL, "jdbc:h2:mem:no-listing-tables;DB_CLOSE_DELAY=-1")
            .applySetting(AvailableSettings.JAKARTA_JDBC_USER, "sa")
            .applySetting(AvailableSettings.HBM2DDL_AUTO, "validate")
            .build();
        try (SessionFactory factory = new MetadataSources(registry)
                .addAnnotatedClass(SearchCurrentListing.class)
                .addAnnotatedClass(SearchListingObservation.class)
                .buildMetadata().buildSessionFactory()) {
            assertThat(factory.isOpen()).isTrue();
        } finally {
            StandardServiceRegistryBuilder.destroy(registry);
        }
    }
}
