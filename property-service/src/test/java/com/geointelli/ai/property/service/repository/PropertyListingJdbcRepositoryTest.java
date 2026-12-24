package com.geointelli.ai.property.service.repository;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** The listing page URL built from the stored permalink, without a database (the SQL is in the PostgreSQL test). */
class PropertyListingJdbcRepositoryTest {

    private static final String PATH = "123-Example-St_Miami_FL_33131_M00000-00000";
    private static final String PAGE = "https://www.realtor.com/realestateandhomes-detail/" + PATH;

    @Test
    @DisplayName("A Realtor.com permalink, the path of the page, becomes the absolute URL of the page")
    void realtorPath() {
        assertThat(PropertyListingJdbcRepository.sourceUrl("REALTOR_COM", PATH)).isEqualTo(PAGE);
        assertThat(PropertyListingJdbcRepository.sourceUrl("REALTOR_COM", "  " + PATH + " ")).isEqualTo(PAGE);
        assertThat(PropertyListingJdbcRepository.sourceUrl("REALTOR_COM", "/" + PATH)).isEqualTo(PAGE);
    }

    @Test
    @DisplayName("A permalink that is already an absolute http or https URL is returned as it is")
    void alreadyAbsolute() {
        assertThat(PropertyListingJdbcRepository.sourceUrl("REALTOR_COM", PAGE)).isEqualTo(PAGE);
        assertThat(PropertyListingJdbcRepository.sourceUrl("REALTOR_COM", "http://www.realtor.com/x"))
                .isEqualTo("http://www.realtor.com/x");
        assertThat(PropertyListingJdbcRepository.sourceUrl("REALTOR_COM", "HTTPS://www.realtor.com/x"))
                .isEqualTo("HTTPS://www.realtor.com/x");
    }

    @Test
    @DisplayName("A null or blank permalink gives no URL")
    void noPermalink() {
        assertThat(PropertyListingJdbcRepository.sourceUrl("REALTOR_COM", null)).isNull();
        assertThat(PropertyListingJdbcRepository.sourceUrl("REALTOR_COM", "")).isNull();
        assertThat(PropertyListingJdbcRepository.sourceUrl("REALTOR_COM", "   ")).isNull();
    }

    @Test
    @DisplayName("Another source gives no URL, since its permalink format is unknown")
    void otherSource() {
        assertThat(PropertyListingJdbcRepository.sourceUrl("OTHER_FEED", PATH)).isNull();
        assertThat(PropertyListingJdbcRepository.sourceUrl("OTHER_FEED", PAGE)).isNull();
        assertThat(PropertyListingJdbcRepository.sourceUrl(null, PATH)).isNull();
    }
}
