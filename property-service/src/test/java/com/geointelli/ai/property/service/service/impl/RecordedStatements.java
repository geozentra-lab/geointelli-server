package com.geointelli.ai.property.service.service.impl;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import org.hibernate.resource.jdbc.spi.StatementInspector;

/**
 * Hibernate statement inspector that records the SQL sent, for tests that check a query's shape. Enable it with the
 * test property {@code spring.jpa.properties.hibernate.session_factory.statement_inspector} set to this class, and
 * clear {@link #SQL} before the call under test.
 */
public class RecordedStatements implements StatementInspector {

    /** SQL sent since the last clear, in order. */
    public static final List<String> SQL = new CopyOnWriteArrayList<>();

    @Override
    public String inspect(String sql) {
        SQL.add(sql);
        return sql;
    }
}
