package com.geointelli.ai.property.service.repository;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.stream.Collectors;

import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Creates the tables of migration V78 in an H2 test database, from the migration file itself. Its
 * {@code SET LOCAL lock_timeout} is PostgreSQL only and is left out. Needs {@code properties} and {@code counties}.
 */
public final class AmenityIndexTables {

    private static final String MIGRATION = "db/migration/V78__add_property_amenities.sql";

    private AmenityIndexTables() {}

    /** Runs V78 unless its tables already exist. */
    public static void create(JdbcTemplate jdbc) {
        Number found = jdbc.queryForObject("SELECT count(*) FROM information_schema.tables "
            + "WHERE lower(table_name) = 'property_amenities' AND lower(table_schema) = lower(current_schema)",
            Number.class);
        if (found != null && found.intValue() > 0) return;
        for (String statement : statements()) jdbc.execute(statement);
    }

    private static String[] statements() {
        try {
            String script = new ClassPathResource(MIGRATION).getContentAsString(StandardCharsets.UTF_8);
            String withoutComments = script.lines()
                .map(line -> line.replaceAll("--.*$", ""))
                .filter(line -> !line.strip().startsWith("SET LOCAL"))
                .collect(Collectors.joining("\n"));
            return Arrays.stream(withoutComments.split(";"))
                .map(String::strip)
                .filter(statement -> !statement.isEmpty())
                .toArray(String[]::new);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
