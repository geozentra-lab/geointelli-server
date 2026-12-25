package com.geointelli.ai.property.service.service.impl;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;
import com.geointelli.ai.property.service.dto.PortfolioFinancialEstimateDTO;
import com.geointelli.ai.property.service.entity.FinancialRecordCategory;
import com.geointelli.ai.property.service.entity.HoldingFinancingType;
import com.geointelli.ai.property.service.entity.HoldingOccupancyStatus;
import com.geointelli.ai.property.service.repository.HoldingEstimateFacts;
import com.geointelli.ai.property.service.repository.PortfolioFinancialAggregate;
import com.geointelli.ai.property.service.repository.PortfolioSummaryRepository;
class PortfolioFinancialSummaryServiceImplTest {
    final PortfolioSummaryRepository repository=mock(PortfolioSummaryRepository.class);
    final PortfolioFinancialSummaryServiceImpl service=new PortfolioFinancialSummaryServiceImpl(repository);
    final LocalDate from=LocalDate.of(2026,10,1), to=LocalDate.of(2026,10,26);
    final LocalDate q1Start=LocalDate.of(2026,1,1), q1End=LocalDate.of(2026,3,31);
    PortfolioFinancialAggregate group(long id,String share,FinancialRecordCategory category,String amount,long count) {
        return new PortfolioFinancialAggregate(id,new BigDecimal(share),category,"USD",new BigDecimal(amount),count,
            LocalDateTime.of(2026,10,26,0,0));
    }
    /** A holding with no rent and no loan payment entered. */
    HoldingEstimateFacts none(long id) {
        return new HoldingEstimateFacts(id,new BigDecimal("100"),HoldingOccupancyStatus.UNKNOWN,null,
            HoldingFinancingType.UNKNOWN,null,null,null,null);
    }
    HoldingEstimateFacts facts(long id,String share,HoldingOccupancyStatus occupancy,String rent,HoldingFinancingType financing,
                               String payment,LocalDate acquired,LocalDate leaseStart,LocalDate leaseEnd) {
        return new HoldingEstimateFacts(id,new BigDecimal(share),occupancy,rent==null ? null : new BigDecimal(rent),financing,
            payment==null ? null : new BigDecimal(payment),acquired,leaseStart,leaseEnd);
    }
    HoldingEstimateFacts rentedFinanced(long id,String share,String rent,String payment) {
        return facts(id,share,HoldingOccupancyStatus.RENTED,rent,HoldingFinancingType.FINANCED,payment,null,null,null);
    }

    @Test void ticketCase_holdingWithoutRecordsGetsALabelledOwnerEstimate_andRecordedTotalsStayZero() {
        when(repository.estimateFacts(10L,95L)).thenReturn(List.of(rentedFinanced(1,"100","4200","3700")));
        when(repository.financials(10L,95L,q1Start,q1End)).thenReturn(List.of());
        var result=service.summarize(10L,95L,q1Start,q1End);
        assertEquals("EMPTY",result.status()); assertEquals(new BigDecimal("0.00"),result.income());
        assertEquals(new BigDecimal("0.00"),result.cashFlow());
        PortfolioFinancialEstimateDTO estimate=result.estimate();
        assertEquals("ESTIMATED",estimate.status()); assertEquals("OWNER_REPORTED_ESTIMATE",estimate.basis());
        assertEquals(new BigDecimal("12600.00"),estimate.rentIncome());
        assertEquals(new BigDecimal("11100.00"),estimate.loanPayments());
        assertEquals(new BigDecimal("1500.00"),estimate.cashFlow());
        assertEquals(1,estimate.estimatedHoldings()); assertEquals(1,estimate.holdingsWithoutRecords());
        assertFalse(estimate.note().contains("SCRUM"));
    }
    @Test void holdingWithRecordsKeepsItsActualsAndIsNeverEstimated_otherHoldingIsEstimatedAtItsShare() {
        when(repository.estimateFacts(1L,8L)).thenReturn(List.of(rentedFinanced(10,"100","2000","1500"),
            rentedFinanced(20,"50","4200","3700")));
        when(repository.financials(1L,8L,q1Start,q1End)).thenReturn(List.of(group(10,"100",FinancialRecordCategory.RENT,"2000",1)));
        var result=service.summarize(1L,8L,q1Start,q1End);
        assertEquals(new BigDecimal("2000.00"),result.income());
        assertEquals(new BigDecimal("2000.00"),result.cashFlow());
        assertEquals(new BigDecimal("6300.00"),result.estimate().rentIncome());
        assertEquals(new BigDecimal("5550.00"),result.estimate().loanPayments());
        assertEquals(new BigDecimal("750.00"),result.estimate().cashFlow());
        assertEquals(1,result.estimate().estimatedHoldings()); assertEquals(1,result.estimate().holdingsWithoutRecords());
    }
    @Test void anyRecordInThePeriod_evenAnExpense_meansTheHoldingIsNotEstimated() {
        when(repository.estimateFacts(1L,8L)).thenReturn(List.of(rentedFinanced(10,"100","4200","3700")));
        when(repository.financials(1L,8L,q1Start,q1End)).thenReturn(List.of(group(10,"100",FinancialRecordCategory.REPAIRS,"300",1)));
        var estimate=service.summarize(1L,8L,q1Start,q1End).estimate();
        assertEquals("NONE",estimate.status()); assertEquals(new BigDecimal("0.00"),estimate.rentIncome());
        assertEquals(new BigDecimal("0.00"),estimate.loanPayments()); assertEquals(0,estimate.holdingsWithoutRecords());
    }
    @Test void rentNeedsRentedAndTheLease_paymentNeedsNonCashFinancing_partialMonthsAreProrated() {
        when(repository.estimateFacts(1L,8L)).thenReturn(List.of(
            // vacant: no rent, but its loan payment still counts from acquisition (Feb 15: 14/28 of Feb + March)
            facts(1,"100",HoldingOccupancyStatus.VACANT,null,HoldingFinancingType.FINANCED,"2800",LocalDate.of(2026,2,15),null,null),
            // rented, lease ended Jan 31: rent for January only
            facts(2,"100",HoldingOccupancyStatus.RENTED,"1000",HoldingFinancingType.CASH,null,null,null,LocalDate.of(2026,1,31)),
            // nothing entered
            none(3)));
        when(repository.financials(1L,8L,q1Start,q1End)).thenReturn(List.of());
        var estimate=service.summarize(1L,8L,q1Start,q1End).estimate();
        assertEquals(new BigDecimal("1000.00"),estimate.rentIncome());
        assertEquals(new BigDecimal("4200.00"),estimate.loanPayments());
        assertEquals(new BigDecimal("-3200.00"),estimate.cashFlow());
        assertEquals(2,estimate.estimatedHoldings()); assertEquals(3,estimate.holdingsWithoutRecords());
        // a vacant holding has no rent to miss; the rented one has no acquisition date
        assertEquals(0,estimate.holdingsWithoutRent()); assertEquals(1,estimate.holdingsWithoutAcquisitionDate());
    }
    @Test void holdingsWithoutRentOrPayment_giveStatusNone() {
        when(repository.estimateFacts(1L,8L)).thenReturn(List.of(none(1),
            facts(2,"100",HoldingOccupancyStatus.RENTED,"0",HoldingFinancingType.FINANCED,"0",null,null,null)));
        when(repository.financials(1L,8L,q1Start,q1End)).thenReturn(List.of());
        var estimate=service.summarize(1L,8L,q1Start,q1End).estimate();
        assertEquals("NONE",estimate.status()); assertEquals(0,estimate.estimatedHoldings());
        assertEquals(2,estimate.holdingsWithoutRecords()); assertEquals(new BigDecimal("0.00"),estimate.cashFlow());
        // holdings that get no amount are not estimated, so they are not counted as incomplete either
        assertEquals(0,estimate.holdingsWithoutRent()); assertEquals(0,estimate.holdingsWithoutAcquisitionDate());
        assertEquals(PortfolioFinancialEstimateDTO.NOTE,estimate.note());
    }
    @Test void rentedHoldingWithoutRent_countsTheLoanPayment_andSaysTheCashFlowLeavesTheRentOut() {
        when(repository.estimateFacts(1L,8L)).thenReturn(List.of(facts(1,"100",HoldingOccupancyStatus.RENTED,null,
            HoldingFinancingType.FINANCED,"3700",LocalDate.of(2025,6,1),null,null)));
        when(repository.financials(1L,8L,q1Start,q1End)).thenReturn(List.of());
        var estimate=service.summarize(1L,8L,q1Start,q1End).estimate();
        assertEquals("ESTIMATED",estimate.status());
        assertEquals(new BigDecimal("0.00"),estimate.rentIncome());
        assertEquals(new BigDecimal("11100.00"),estimate.loanPayments());
        assertEquals(new BigDecimal("-11100.00"),estimate.cashFlow());
        assertEquals(1,estimate.estimatedHoldings());
        assertEquals(1,estimate.holdingsWithoutRent()); assertEquals(0,estimate.holdingsWithoutAcquisitionDate());
        assertEquals(PortfolioFinancialEstimateDTO.NOTE+" 1 property has a loan payment but no rent entered, "
            + "so this cash flow does not include their rent.",estimate.note());
    }
    @Test void unknownOccupancyWithALoanPaymentIsWithoutRent_vacantOwnerOccupiedAndEndedLeasesAreNot() {
        LocalDate acquired=LocalDate.of(2025,6,1);
        when(repository.estimateFacts(1L,8L)).thenReturn(List.of(
            facts(1,"100",HoldingOccupancyStatus.UNKNOWN,null,HoldingFinancingType.FINANCED,"1000",acquired,null,null),
            facts(2,"100",HoldingOccupancyStatus.UNKNOWN,null,HoldingFinancingType.UNKNOWN,"1000",acquired,null,null),
            facts(3,"100",HoldingOccupancyStatus.VACANT,null,HoldingFinancingType.FINANCED,"1000",acquired,null,null),
            facts(4,"100",HoldingOccupancyStatus.OWNER_OCCUPIED,null,HoldingFinancingType.FINANCED,"1000",acquired,null,null),
            // rent entered, but the lease ended before the period: known to bring no rent
            facts(5,"100",HoldingOccupancyStatus.RENTED,"2000",HoldingFinancingType.FINANCED,"1000",acquired,null,
                LocalDate.of(2025,12,31))));
        when(repository.financials(1L,8L,q1Start,q1End)).thenReturn(List.of());
        var estimate=service.summarize(1L,8L,q1Start,q1End).estimate();
        assertEquals(new BigDecimal("0.00"),estimate.rentIncome());
        assertEquals(new BigDecimal("15000.00"),estimate.loanPayments());
        assertEquals(5,estimate.estimatedHoldings());
        assertEquals(2,estimate.holdingsWithoutRent());
        assertTrue(estimate.note().contains("2 properties have a loan payment but no rent entered"));
    }
    @Test void estimatedHoldingsWithoutAcquisitionDate_areCountedAndNamedInTheNote() {
        when(repository.estimateFacts(1L,8L)).thenReturn(List.of(
            rentedFinanced(1,"100","4200","3700"),
            facts(2,"100",HoldingOccupancyStatus.RENTED,"1000",HoldingFinancingType.CASH,null,LocalDate.of(2025,1,1),null,null),
            none(3)));
        when(repository.financials(1L,8L,q1Start,q1End)).thenReturn(List.of());
        var estimate=service.summarize(1L,8L,q1Start,q1End).estimate();
        assertEquals(2,estimate.estimatedHoldings()); assertEquals(3,estimate.holdingsWithoutRecords());
        assertEquals(1,estimate.holdingsWithoutAcquisitionDate()); assertEquals(0,estimate.holdingsWithoutRent());
        assertEquals(PortfolioFinancialEstimateDTO.NOTE+" 1 property has no purchase date, "
            + "so the estimate starts at the beginning of the period.",estimate.note());
    }
    @Test void completeEstimate_hasTheShortNoteOnly() {
        when(repository.estimateFacts(1L,8L)).thenReturn(List.of(facts(1,"100",HoldingOccupancyStatus.RENTED,"4200",
            HoldingFinancingType.FINANCED,"3700",LocalDate.of(2025,1,1),null,null)));
        when(repository.financials(1L,8L,q1Start,q1End)).thenReturn(List.of());
        var estimate=service.summarize(1L,8L,q1Start,q1End).estimate();
        assertEquals(new BigDecimal("1500.00"),estimate.cashFlow());
        assertEquals(0,estimate.holdingsWithoutRent()); assertEquals(0,estimate.holdingsWithoutAcquisitionDate());
        assertEquals(PortfolioFinancialEstimateDTO.NOTE,estimate.note());
    }
    @Test void recordedNoteSaysTheEstimateIsKeptApart() {
        when(repository.estimateFacts(1L,8L)).thenReturn(List.of(rentedFinanced(1,"100","4200","3700")));
        when(repository.financials(1L,8L,q1Start,q1End)).thenReturn(List.of());
        String note=service.summarize(1L,8L,q1Start,q1End).note();
        assertFalse(note.contains("projected rent"));
        assertTrue(note.contains("never added to them"));
    }
    @Test void holdingBoughtAfterThePeriod_isNotEstimated() {
        when(repository.estimateFacts(1L,8L)).thenReturn(List.of(facts(1,"100",HoldingOccupancyStatus.RENTED,"4200",
            HoldingFinancingType.FINANCED,"3700",LocalDate.of(2026,6,1),null,null)));
        when(repository.financials(1L,8L,q1Start,q1End)).thenReturn(List.of());
        var estimate=service.summarize(1L,8L,q1Start,q1End).estimate();
        assertEquals("NONE",estimate.status()); assertEquals(new BigDecimal("0.00"),estimate.rentIncome());
    }
    @Test void sumsActualsByCategoryAndOwnershipWithoutDoublingShares() {
        when(repository.estimateFacts(1L,8L)).thenReturn(List.of(none(10),none(20),none(30)));
        when(repository.financials(1L,8L,from,to)).thenReturn(List.of(
            group(10,"50",FinancialRecordCategory.RENT,"3000",2),
            group(10,"50",FinancialRecordCategory.MORTGAGE_PAYMENT,"1000",1),
            group(20,"100",FinancialRecordCategory.REPAIRS,"2000",1)));
        var result=service.summarize(1L,8L,from,to);
        assertEquals(new BigDecimal("1500.00"),result.income()); assertEquals(new BigDecimal("2500.00"),result.expenses());
        assertEquals(new BigDecimal("-1000.00"),result.cashFlow()); assertEquals(4,result.recordCount());
        assertEquals(2,result.holdingsWithRecords()); assertEquals(3,result.totalHoldings());
        assertEquals(3,result.categories().size());
    }
    @Test void missingRecordsAreEmptyNotProjectedRent() {
        when(repository.estimateFacts(1L,8L)).thenReturn(List.of(none(10),none(20))); when(repository.financials(1L,8L,from,to)).thenReturn(List.of());
        var result=service.summarize(1L,8L,from,to); assertEquals("EMPTY",result.status());
        assertEquals(new BigDecimal("0.00"),result.cashFlow()); assertEquals(0,result.holdingsWithRecords());
        assertTrue(result.categories().isEmpty());
    }
    @Test void rejectsMixedCurrenciesInsteadOfSilentlyCombiningThem() {
        when(repository.financials(1L,8L,from,to)).thenReturn(List.of(new PortfolioFinancialAggregate(10L,BigDecimal.TEN,
            FinancialRecordCategory.RENT,"EUR",BigDecimal.TEN,1L,null)));
        assertThrows(IllegalStateException.class,()->service.summarize(1L,8L,from,to));
    }
    @Test void rejectsReversedDatesBeforeQuerying() {
        assertThrows(IllegalArgumentException.class,()->service.summarize(1L,8L,to,from)); verifyNoInteractions(repository);
    }
    @Test void roundedDisplayedTotalsStillSatisfyCashFlowEquation() {
        when(repository.financials(1L,8L,from,to)).thenReturn(List.of(group(10,"50",FinancialRecordCategory.RENT,"0.01",1),
            group(10,"10",FinancialRecordCategory.REPAIRS,"0.01",1)));
        var result=service.summarize(1L,8L,from,to);
        assertEquals(result.income().subtract(result.expenses()),result.cashFlow());
        assertEquals(new BigDecimal("0.01"),result.income());
    }
}
