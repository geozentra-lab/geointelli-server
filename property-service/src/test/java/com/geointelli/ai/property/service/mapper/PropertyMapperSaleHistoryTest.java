package com.geointelli.ai.property.service.mapper;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;

import com.geointelli.ai.property.service.dto.PropertyDTO;
import com.geointelli.ai.property.service.dto.SaleDTO;
import com.geointelli.ai.property.service.entity.County;
import com.geointelli.ai.property.service.entity.Property;
import com.geointelli.ai.property.service.entity.Sale;
import com.geointelli.ai.property.service.service.impl.QualifiedSaleRule;

/** SCRUM-228: PropertyMapper.toDTO returns the qualified sales only, newest first; toEntity keeps every sale. */
@SpringJUnitConfig(classes = {PropertyMapperImpl.class, OwnerMapperImpl.class, AddressMapperImpl.class,
        AssessmentMapperImpl.class, BuildingMapperImpl.class, LandMapperImpl.class, SaleMapperImpl.class,
        TaxMapperImpl.class, ParcelMapperImpl.class, GeometryMapperImpl.class, QualifiedSaleHistoryMapper.class,
        QualifiedSaleRule.class})
public class PropertyMapperSaleHistoryTest {

    @Autowired PropertyMapper mapper;

    public static Property property(String countyFips, Sale... sales) {
        Property property = new Property();
        property.setId(1234L);
        if (countyFips != null) {
            County county = new County();
            county.setId(7L);
            county.setName("Seminole");
            county.setFipsCode(countyFips);
            property.setCounty(county);
        }
        property.setSales(new ArrayList<>(List.of(sales)));
        return property;
    }

    public static Sale sale(long id, String date, String price, String code, String description) {
        Sale sale = new Sale();
        sale.setId(id);
        sale.setSaleDate(LocalDate.parse(date));
        sale.setSalePrice(new BigDecimal(price));
        sale.setQualifiedFlag(code);
        sale.setQualificationDescription(description);
        return sale;
    }

    /** The seven sales of the story: only A (2024) and G (2003) are qualified. */
    public static Sale[] history() {
        return new Sale[] {
            sale(7, "2003-09-30", "190000", "02", "Qualified on documented evidence"),
            sale(2, "2021-06-02", "100", "11", "Corrective deed"),
            sale(5, "2012-08-20", "150000", "12", "Financial institution"),
            sale(1, "2024-03-10", "420000", "01", "Qualified"),
            sale(6, "2008-02-11", "280000", "ZZ", null),
            sale(3, "2019-01-15", "350000", "30", "Between relatives"),
            sale(4, "2015-05-01", "2000000", "05", "Multi-parcel sale"),
        };
    }

    @Test
    @DisplayName("Only the qualified sales are returned, newest first, with their fields")
    void qualifiedOnlyNewestFirst() {
        Property property = property("12117", history());

        PropertyDTO dto = mapper.toDTO(property);

        assertThat(dto.getSales()).extracting(SaleDTO::getId).containsExactly(1L, 7L);
        SaleDTO newest = dto.getSales().get(0);
        assertThat(newest.getSaleDate()).isEqualTo(LocalDate.of(2024, 3, 10));
        assertThat(newest.getSalePrice()).isEqualByComparingTo("420000");
        assertThat(newest.getQualifiedFlag()).isEqualTo("01");
        assertThat(dto.getExcludedSaleCount()).as("the five transfers left out").isEqualTo(5);
        assertThat(property.getSales()).as("the entity keeps every sale").hasSize(7);
    }

    @Test
    @DisplayName("A $0/$100 deed, a family transfer, a multi-parcel sale and an unknown code are not returned")
    void nonQualifiedLeftOut() {
        PropertyDTO dto = mapper.toDTO(property("12117",
                sale(1, "2022-01-01", "0", "01", null),
                sale(2, "2022-02-01", "100", "11", null),
                sale(3, "2022-03-01", "300000", "30", null),
                sale(4, "2022-04-01", "900000", "05", null),
                sale(5, "2022-05-01", "300000", "ZZ", null),
                sale(6, "2022-06-01", "300000", null, null)));

        assertThat(dto.getSales()).isEmpty();
        assertThat(dto.getExcludedSaleCount()).as("recorded transfers, none qualified: not 'never sold'").isEqualTo(6);
    }

    @Test
    @DisplayName("A lower-case or padded code is read as the county's code; future and pre-1900 dates are left out")
    void codeCaseAndDates() {
        PropertyDTO dto = mapper.toDTO(property("12086",
                sale(1, "2023-01-01", "500000", " q ", "Sales which are qualified"),
                sale(2, "2099-01-01", "600000", "Q", "Sales which are qualified"),
                sale(3, "1899-12-31", "400000", "Q", "Sales which are qualified")));

        assertThat(dto.getSales()).extracting(SaleDTO::getId).containsExactly(1L);
        assertThat(dto.getExcludedSaleCount()).isEqualTo(2);
    }

    @Test
    @DisplayName("Miami-Dade: a Q sale on a multi-parcel deed is left out, a plain Q sale is kept")
    void descriptionRule() {
        PropertyDTO dto = mapper.toDTO(property("12086",
                sale(1, "2023-01-01", "500000", "Q", "QUAL ON DOS, MULTI-PARCEL"),
                sale(2, "2020-01-01", "400000", "Q", "Sales which are qualified")));

        assertThat(dto.getSales()).extracting(SaleDTO::getId).containsExactly(2L);
    }

    @Test
    @DisplayName("A county without a FIPS code, or no county: an empty history, not every sale")
    void unknownCounty() {
        PropertyDTO noCounty = mapper.toDTO(property(null, history()));
        assertThat(noCounty.getSales()).isEmpty();
        assertThat(noCounty.getExcludedSaleCount()).isEqualTo(7);

        Property noFips = property("12117", history());
        noFips.getCounty().setFipsCode(null);
        PropertyDTO dto = mapper.toDTO(noFips);
        assertThat(dto.getSales()).isEmpty();
        assertThat(dto.getExcludedSaleCount()).isEqualTo(7);
    }

    @Test
    @DisplayName("A county without rules (outside Florida and Maricopa): an empty history, every sale counted as left out")
    void countyWithoutRules() {
        PropertyDTO dto = mapper.toDTO(property("06037", history()));
        assertThat(dto.getSales()).isEmpty();
        assertThat(dto.getExcludedSaleCount()).isEqualTo(7);
    }

    @Test
    @DisplayName("A property without sales: an empty, modifiable list and nothing left out")
    void noSales() {
        PropertyDTO dto = mapper.toDTO(property("12117"));

        assertThat(dto.getSales()).isEmpty();
        assertThat(dto.getExcludedSaleCount()).isZero();
        dto.getSales().add(new SaleDTO());
        assertThat(dto.getSales()).hasSize(1);
    }

    @Test
    @DisplayName("toEntity is not filtered: an import keeps every sale it maps")
    void toEntityKeepsEverySale() {
        PropertyDTO dto = new PropertyDTO();
        List<SaleDTO> sales = new ArrayList<>();
        for (String code : List.of("01", "11", "30")) {
            SaleDTO sale = new SaleDTO();
            sale.setSalePrice(new BigDecimal("100"));
            sale.setQualifiedFlag(code);
            sales.add(sale);
        }
        dto.setSales(sales);

        assertThat(mapper.toEntity(dto).getSales()).extracting(Sale::getQualifiedFlag).containsExactly("01", "11", "30");
    }
}
