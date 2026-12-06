package com.geointelli.ai.property.service.service.impl;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.geointelli.ai.property.service.enums.RecordedSaleExclusion;
import com.geointelli.ai.property.service.repository.RecordedSale;
import com.geointelli.ai.property.service.service.impl.SaleQualificationMapping.Decision;

/**
 * The cleaning rules of the monthly sale prices (SCRUM-220); see docs/recorded-sale-prices.md. Pure functions, so
 * every rule is unit-tested without a database.
 */
public final class RecordedSaleRules {

    /** Sale dates are Florida (and Arizona) calendar dates; "today" is taken in Eastern time. */
    public static final ZoneId ZONE = ZoneId.of("America/New_York");
    /** Sales dated before this are data errors. */
    public static final LocalDate EARLIEST_SALE = LocalDate.of(1900, 1, 1);
    /** Default price floor: below it a "sale" is a nominal transfer (gift, $100 deeds, parking spaces). */
    public static final BigDecimal DEFAULT_PRICE_FLOOR = new BigDecimal("10000");
    /** Heated areas outside this range are data errors or not homes; such sales get no price per square foot. */
    public static final BigDecimal MIN_HEATED_AREA = new BigDecimal("200");
    public static final BigDecimal MAX_HEATED_AREA = new BigDecimal("20000");
    /** Maricopa County, Arizona: the only non-Florida county whose qualification and use codes are mapped. */
    public static final String MARICOPA_FIPS = "04013";

    /**
     * Florida DOR land use codes kept: 01 single family (townhouses included), 02 mobile home, 04 condominium,
     * 05 cooperative, 08 multi-family under 10 units. Left out: 00 vacant, 03 multi-family of 10 units or more,
     * 06 retirement home, 07 miscellaneous residential (boarding homes, migrant camps), 09 common elements, and
     * every commercial, industrial, agricultural and institutional code.
     */
    public static final Set<Integer> FLORIDA_RESIDENTIAL_USES = Set.of(1, 2, 4, 5, 8);

    private static final Pattern DIGITS = Pattern.compile("\\d{1,6}");
    private static final Pattern BROWARD_STYLE = Pattern.compile("(\\d{2})-\\d{2}");
    private static final Pattern ZIP = Pattern.compile("(\\d{5})(?:-?\\d{4})?");

    private RecordedSaleRules() {
    }

    /**
     * Why the sale is left out, or null when it counts. The rules run in the order of {@link RecordedSaleExclusion}.
     */
    public static RecordedSaleExclusion exclusion(RecordedSale sale, SaleQualificationMapping mapping,
            LocalDate runDate, BigDecimal priceFloor) {
        if (sale.duplicate()) return RecordedSaleExclusion.DUPLICATE_RECORD;
        if (sale.saleDate() == null || sale.saleDate().isBefore(EARLIEST_SALE) || sale.saleDate().isAfter(runDate)) {
            return RecordedSaleExclusion.INVALID_DATE;
        }
        if (!covered(sale.countyFips())) return RecordedSaleExclusion.COUNTY_NOT_COVERED;
        if (sale.code() == null || sale.code().isBlank()) return RecordedSaleExclusion.BLANK_CODE;
        Decision decision = mapping.decide(sale.countyFips(), sale.code().trim(), sale.description());
        if (decision == null) return RecordedSaleExclusion.UNMAPPED_CODE;
        if (decision == Decision.EXCLUDED) return RecordedSaleExclusion.EXCLUDED_CODE;
        if (decision == Decision.MULTI_PARCEL) return RecordedSaleExclusion.MULTI_PARCEL_CODE;
        if (sale.multiParcelDeed()) return RecordedSaleExclusion.MULTI_PARCEL_DEED;
        if (sale.price() == null || sale.price().compareTo(priceFloor) < 0) return RecordedSaleExclusion.PRICE_BELOW_FLOOR;
        if (!residential(sale.countyFips(), sale.useCode())) return RecordedSaleExclusion.NOT_RESIDENTIAL;
        return null;
    }

    /** Whether the county's qualification and use codes are mapped: every Florida county, and Maricopa. */
    public static boolean covered(String countyFips) {
        return countyFips != null && (countyFips.startsWith(SaleQualificationMapping.FLORIDA_FIPS)
                || countyFips.equals(MARICOPA_FIPS));
    }

    /** Whether the parcel's use code is a residential one of {@link #FLORIDA_RESIDENTIAL_USES} or of Maricopa. */
    public static boolean residential(String countyFips, String useCode) {
        if (countyFips == null || useCode == null) return false;
        if (countyFips.equals(MARICOPA_FIPS)) return maricopaResidential(useCode.trim());
        Integer use = floridaUseCode(useCode);
        return use != null && FLORIDA_RESIDENTIAL_USES.contains(use);
    }

    /**
     * The 2-digit Florida DOR land use code of a county's own code. Counties store it in several layouts: as is
     * ({@code 01}, Collier and Lee {@code 1}), with a 2-digit suffix ({@code 0101}, Lee {@code 100} and
     * {@code 1000}, Alachua {@code 00100}, Santa Rosa {@code 000100}), zero-padded to 3 digits (DeSoto, Lake, Pasco,
     * Sarasota {@code 001}) or as {@code 01-01} (Broward). Null when the code is none of these.
     */
    public static Integer floridaUseCode(String useCode) {
        if (useCode == null) return null;
        String code = useCode.trim();
        Matcher broward = BROWARD_STYLE.matcher(code);
        if (broward.matches()) return Integer.valueOf(broward.group(1));
        if (!DIGITS.matcher(code).matches()) return null;
        int value = Integer.parseInt(code);
        if (code.length() <= 2) return value;
        if (code.length() == 3 && code.charAt(0) == '0') return value;
        return value / 100;
    }

    /**
     * Maricopa property use codes kept: 01xx single family residence (except 0197, associated parcels), 07xx
     * condominiums and townhouses (except 0716, common area), 0320-0349 duplex, triplex and fourplex. Manufactured
     * home codes (08xx) mix land-only and home parcels, so they are left out.
     */
    static boolean maricopaResidential(String code) {
        if (!code.matches("\\d{4}")) return false;
        int value = Integer.parseInt(code);
        return (value / 100 == 1 && value != 197) || (value / 100 == 7 && value != 716)
                || (value >= 320 && value <= 349);
    }

    /** The first 5 digits of a ZIP or ZIP+4, or null when the value is not one (or is 00000). */
    public static String zip5(String zip) {
        if (zip == null) return null;
        Matcher matcher = ZIP.matcher(zip.trim());
        if (!matcher.matches() || matcher.group(1).equals("00000")) return null;
        return matcher.group(1);
    }

    /** Price per heated square foot, or null when the heated area is missing or outside 200-20,000 sq ft. */
    public static BigDecimal pricePerSqft(BigDecimal price, BigDecimal heatedArea) {
        if (price == null || heatedArea == null || heatedArea.compareTo(MIN_HEATED_AREA) < 0
                || heatedArea.compareTo(MAX_HEATED_AREA) > 0) {
            return null;
        }
        return price.divide(heatedArea, 6, RoundingMode.HALF_UP);
    }
}
