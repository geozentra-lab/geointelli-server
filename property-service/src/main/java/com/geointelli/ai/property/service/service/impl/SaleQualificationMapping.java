package com.geointelli.ai.property.service.service.impl;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;

/**
 * Which recorded sales count in the monthly sale prices (SCRUM-220), read from the reviewed resource file
 * {@code market/sale-qualification-codes.csv}. A code rule gives the decision of a qualification code in one county,
 * or ({@code *}) the decision of a Florida DOR code in every Florida county; a description rule makes the sales of a
 * code stricter when their qualification description starts with a given text. The stricter decision wins.
 */
public final class SaleQualificationMapping {

    /** Classpath location of the reviewed mapping. */
    public static final String RESOURCE = "market/sale-qualification-codes.csv";
    /** County column value of a Florida DOR code (rule of every Florida county). */
    public static final String ANY = "*";
    /** State FIPS prefix of the counties the {@code *} code rules apply to. */
    static final String FLORIDA_FIPS = "12";

    private static final Pattern FIPS5 = Pattern.compile("\\d{5}");
    private static final CSVFormat FORMAT = CSVFormat.DEFAULT.builder().setHeader().setSkipHeaderRecord(true)
            .setCommentMarker('#').setIgnoreEmptyLines(true).get();
    private static final List<String> COLUMNS = List.of("county_fips", "code", "description_prefix", "decision",
            "reason");

    /** Decision of a code; declared from the least to the most strict. */
    public enum Decision { QUALIFIED, MULTI_PARCEL, EXCLUDED;

        Decision stricter(Decision other) {
            return other == null || other.ordinal() <= ordinal() ? this : other;
        }
    }

    /** One rule of the file; {@code descriptionPrefix} is null for a code rule. */
    public record Rule(String countyFips, String code, String descriptionPrefix, Decision decision, String reason) { }

    private final Map<String, Rule> codeRules = new HashMap<>();
    private final List<Rule> descriptionRules = new ArrayList<>();
    private final Set<String> qualifiedCodes = new TreeSet<>();
    private final String version;

    private SaleQualificationMapping(List<Rule> rules, String version) {
        this.version = version;
        Set<String> descriptionKeys = new HashSet<>();
        for (Rule rule : rules) {
            if (rule.descriptionPrefix() == null) {
                if (codeRules.putIfAbsent(key(rule.countyFips(), rule.code()), rule) != null) {
                    throw new IllegalArgumentException("Two rules for county " + rule.countyFips() + " and code '"
                            + rule.code() + "'");
                }
                if (rule.decision() == Decision.QUALIFIED) qualifiedCodes.add(rule.code());
            } else {
                if (rule.decision() == Decision.QUALIFIED) {
                    throw new IllegalArgumentException("A description rule may only exclude: county "
                            + rule.countyFips() + ", code '" + rule.code() + "', '" + rule.descriptionPrefix() + "'");
                }
                if (!descriptionKeys.add(rule.countyFips() + "|" + rule.code() + "|" + rule.descriptionPrefix())) {
                    throw new IllegalArgumentException("Two description rules for county " + rule.countyFips()
                            + ", code '" + rule.code() + "' and '" + rule.descriptionPrefix() + "'");
                }
                descriptionRules.add(rule);
            }
        }
    }

    /** Loads the reviewed mapping from the classpath. */
    public static SaleQualificationMapping load() {
        try (InputStream in = SaleQualificationMapping.class.getClassLoader().getResourceAsStream(RESOURCE)) {
            if (in == null) throw new IllegalStateException("Missing classpath resource " + RESOURCE);
            return parse(in.readAllBytes());
        } catch (IOException unreadable) {
            throw new IllegalStateException("Cannot read " + RESOURCE, unreadable);
        }
    }

    /** Parses a mapping file; every invalid line is an error, so a bad edit fails at startup, not in a run. */
    public static SaleQualificationMapping parse(byte[] content) {
        List<Rule> rules = new ArrayList<>();
        try (Reader reader = new InputStreamReader(new java.io.ByteArrayInputStream(content), StandardCharsets.UTF_8);
                CSVParser parser = FORMAT.parse(reader)) {
            if (!parser.getHeaderNames().equals(COLUMNS)) {
                throw new IllegalArgumentException("The mapping header must be " + String.join(",", COLUMNS));
            }
            for (CSVRecord record : parser) {
                rules.add(rule(record));
            }
        } catch (IOException unreadable) {
            throw new IllegalArgumentException("Unreadable mapping: " + unreadable.getMessage(), unreadable);
        }
        return new SaleQualificationMapping(rules, sha256(content).substring(0, 12));
    }

    private static Rule rule(CSVRecord record) {
        String line = "mapping rule " + record.getRecordNumber() + ": ";
        if (!record.isConsistent()) throw new IllegalArgumentException(line + "expected " + COLUMNS.size() + " columns");
        String county = record.get("county_fips").trim();
        String code = record.get("code").trim();
        String prefix = record.get("description_prefix").trim().toLowerCase(Locale.ROOT);
        String reason = record.get("reason").trim();
        if (!county.equals(ANY) && !FIPS5.matcher(county).matches()) {
            throw new IllegalArgumentException(line + "county_fips must be 5 digits or *, got '" + county + "'");
        }
        if (code.isEmpty()) throw new IllegalArgumentException(line + "code is empty (blank codes are never mapped)");
        if (prefix.isEmpty() && code.equals(ANY)) {
            throw new IllegalArgumentException(line + "code * is only allowed in a description rule");
        }
        if (reason.isEmpty()) throw new IllegalArgumentException(line + "reason is empty");
        Decision decision;
        try {
            decision = Decision.valueOf(record.get("decision").trim());
        } catch (IllegalArgumentException unknown) {
            throw new IllegalArgumentException(line + "decision must be QUALIFIED, EXCLUDED or MULTI_PARCEL");
        }
        return new Rule(county, code, prefix.isEmpty() ? null : prefix, decision, reason);
    }

    /**
     * Decision of a sale with the given (trimmed, non-blank) code, or null when no code rule covers it.
     * @param description qualification description of the sale, or null
     */
    public Decision decide(String countyFips, String code, String description) {
        Rule codeRule = codeRule(countyFips, code);
        if (codeRule == null) return null;
        Decision decision = codeRule.decision();
        if (description == null || decision == Decision.EXCLUDED) return decision;
        String text = description.trim().toLowerCase(Locale.ROOT);
        for (Rule rule : descriptionRules) {
            if ((rule.countyFips().equals(ANY) || rule.countyFips().equals(countyFips))
                    && (rule.code().equals(ANY) || rule.code().equals(code))
                    && text.startsWith(rule.descriptionPrefix())) {
                decision = decision.stricter(rule.decision());
            }
        }
        return decision;
    }

    /** Code rule of the county, else the Florida-wide one for a Florida county; null when none. */
    public Rule codeRule(String countyFips, String code) {
        if (countyFips == null || code == null) return null;
        Rule rule = codeRules.get(key(countyFips, code));
        if (rule == null && countyFips.startsWith(FLORIDA_FIPS)) rule = codeRules.get(key(ANY, code));
        return rule;
    }

    /** Codes that some rule qualifies: the only ones whose description can change the decision. */
    public Set<String> qualifiedCodes() {
        return Set.copyOf(qualifiedCodes);
    }

    /** Number of code rules per decision, then of description rules, for the documentation and the logs. */
    public Map<String, Integer> summary() {
        Map<String, Integer> counts = new java.util.LinkedHashMap<>();
        for (Decision decision : Decision.values()) counts.put(decision.name(), 0);
        codeRules.values().forEach(rule -> counts.merge(rule.decision().name(), 1, Integer::sum));
        counts.put("DESCRIPTION_RULES", descriptionRules.size());
        return counts;
    }

    /** First 12 hex digits of the SHA-256 of the file: names the mapping a run used. */
    public String version() {
        return version;
    }

    private static String key(String countyFips, String code) {
        return countyFips + "|" + code;
    }

    private static String sha256(byte[] content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
