package com.geointelli.ai.property.service.service.impl;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import com.geointelli.ai.property.service.dto.PortfolioFinancialCategoryDTO;
import com.geointelli.ai.property.service.dto.PortfolioFinancialEstimateDTO;
import com.geointelli.ai.property.service.dto.PortfolioFinancialSummaryDTO;
import com.geointelli.ai.property.service.entity.FinancialRecordCategory;
import com.geointelli.ai.property.service.entity.FinancialRecordType;
import com.geointelli.ai.property.service.entity.HoldingFinancingType;
import com.geointelli.ai.property.service.entity.HoldingOccupancyStatus;
import com.geointelli.ai.property.service.repository.HoldingEstimateFacts;
import com.geointelli.ai.property.service.repository.PortfolioFinancialAggregate;
import com.geointelli.ai.property.service.repository.PortfolioSummaryRepository;
import com.geointelli.ai.property.service.service.PortfolioFinancialSummaryService;

/**
 * Recorded cash activity uses category direction and ownership share exactly once; the recorded totals never contain a
 * projected amount. The owner-reported estimate for holdings without records in the period is computed apart, in
 * {@code estimate}, and never added to those totals.
 */
@Service
public class PortfolioFinancialSummaryServiceImpl implements PortfolioFinancialSummaryService {
    private final PortfolioSummaryRepository repository;
    public PortfolioFinancialSummaryServiceImpl(PortfolioSummaryRepository repository) { this.repository=repository; }
    @Override
    @Transactional(readOnly=true, propagation=Propagation.REQUIRES_NEW, isolation=Isolation.REPEATABLE_READ)
    public PortfolioFinancialSummaryDTO summarize(Long portfolioId, Long userId, LocalDate fromDate, LocalDate toDate) {
        if (fromDate==null || toDate==null || fromDate.isAfter(toDate)) throw new IllegalArgumentException("Invalid reporting period");
        List<HoldingEstimateFacts> holdings=repository.estimateFacts(portfolioId,userId);
        long total=holdings.size();
        List<PortfolioFinancialAggregate> groups=repository.financials(portfolioId,userId,fromDate,toDate);
        Map<FinancialRecordCategory,BigDecimal> amounts=new EnumMap<>(FinancialRecordCategory.class);
        Map<FinancialRecordCategory,Long> counts=new EnumMap<>(FinancialRecordCategory.class);
        Set<Long> covered=new HashSet<>();
        BigDecimal income=BigDecimal.ZERO, expenses=BigDecimal.ZERO;
        long recordCount=0;
        LocalDateTime updated=null;
        for (PortfolioFinancialAggregate group:groups) {
            if (!"USD".equals(group.currency())) throw new IllegalStateException("Unsupported financial-record currency");
            BigDecimal amount=money(group.amount().multiply(group.share().movePointLeft(2)));
            amounts.merge(group.category(),amount,BigDecimal::add);
            counts.merge(group.category(),group.recordCount(),Long::sum);
            if (group.category().getType()==FinancialRecordType.INCOME) income=income.add(amount);
            else expenses=expenses.add(amount);
            covered.add(group.holdingId()); recordCount+=group.recordCount();
            if (group.updatedAt()!=null && (updated==null || group.updatedAt().isAfter(updated))) updated=group.updatedAt();
        }
        List<PortfolioFinancialCategoryDTO> categories=new ArrayList<>();
        for (FinancialRecordCategory category:amounts.keySet()) categories.add(new PortfolioFinancialCategoryDTO(
            category,category.getType(),money(amounts.get(category)),counts.get(category)));
        return new PortfolioFinancialSummaryDTO(recordCount==0 ? "EMPTY" : "RECORDED","ACTUAL_RECORDED_CASH","USD",fromDate,toDate,
            money(income),money(expenses),money(income.subtract(expenses)),recordCount,covered.size(),total,updated,
            List.copyOf(categories),"Inclusive transactionDate range; coverage periods do not prorate payments. "
            + "Amounts use current ownership share and round HALF_UP to cents per holding/category aggregate. Zero means no recorded cash, not proof of no costs. "
            + "Mortgage payments include recorded principal/interest together; no profit or ROI is inferred. "
            + "These totals hold recorded cash only: the estimate from the rent and loan payment you entered is shown "
            + "separately and never added to them.",
            estimate(holdings,covered,fromDate,toDate));
    }

    /**
     * Owner-reported estimate (SCRUM-244) for the holdings without any record in the period, never mixed into the
     * recorded totals: the contract rent of a RENTED holding while held and leased, and the monthly loan payment of a
     * non-CASH holding while held, both prorated by day for partly covered months (same rule as the investor card,
     * {@link InvestorIncomeExpensesReturnsServiceImpl#periodRent}), times the ownership share and rounded to cents
     * per holding.
     *
     * <p>Two counts say when the estimate is incomplete: holdings whose loan payment is counted while their rent is
     * unknown (occupancy UNKNOWN, or RENTED without a rent), so a negative cash flow is not read as complete; and
     * estimated holdings without an acquisition date, estimated from {@code fromDate}. The note names both.
     */
    static PortfolioFinancialEstimateDTO estimate(List<HoldingEstimateFacts> holdings, Set<Long> covered,
                                                  LocalDate fromDate, LocalDate toDate) {
        BigDecimal rent=BigDecimal.ZERO, payments=BigDecimal.ZERO;
        long withoutRecords=0, estimated=0, withoutRent=0, withoutAcquisitionDate=0;
        for (HoldingEstimateFacts holding:holdings) {
            if (covered.contains(holding.holdingId())) continue;
            withoutRecords++;
            BigDecimal holdingRent=BigDecimal.ZERO, holdingPayment=BigDecimal.ZERO;
            if (holding.occupancy()==HoldingOccupancyStatus.RENTED && positive(holding.monthlyRent()))
                holdingRent=money(InvestorIncomeExpensesReturnsServiceImpl.periodRent(byShare(holding.monthlyRent(),holding.share()),
                    holding.acquisitionDate(),holding.leaseStartDate(),holding.leaseEndDate(),fromDate,toDate));
            if (holding.financingType()!=HoldingFinancingType.CASH && positive(holding.monthlyPayment()))
                holdingPayment=money(InvestorIncomeExpensesReturnsServiceImpl.periodRent(byShare(holding.monthlyPayment(),holding.share()),
                    holding.acquisitionDate(),null,null,fromDate,toDate));
            if (holdingRent.signum()==0 && holdingPayment.signum()==0) continue;
            estimated++;
            if (holdingRent.signum()==0 && rentUnknown(holding)) withoutRent++;
            if (holding.acquisitionDate()==null) withoutAcquisitionDate++;
            rent=rent.add(holdingRent); payments=payments.add(holdingPayment);
        }
        return new PortfolioFinancialEstimateDTO(estimated>0 ? PortfolioFinancialEstimateDTO.STATUS_ESTIMATED
            : PortfolioFinancialEstimateDTO.STATUS_NONE,PortfolioFinancialEstimateDTO.BASIS,money(rent),money(payments),
            money(rent.subtract(payments)),estimated,withoutRecords,withoutRent,withoutAcquisitionDate,
            PortfolioFinancialEstimateDTO.note(withoutRent,withoutAcquisitionDate));
    }
    /** Occupancy unknown, or rented without a monthly rent: a vacant or owner-occupied holding has no rent to miss. */
    private static boolean rentUnknown(HoldingEstimateFacts holding) {
        HoldingOccupancyStatus occupancy=holding.occupancy();
        return occupancy==null || occupancy==HoldingOccupancyStatus.UNKNOWN
            || (occupancy==HoldingOccupancyStatus.RENTED && !positive(holding.monthlyRent()));
    }
    private static boolean positive(BigDecimal value) { return value!=null && value.signum()>0; }
    private static BigDecimal byShare(BigDecimal amount, BigDecimal sharePercent) { return amount.multiply(sharePercent).movePointLeft(2); }
    private static BigDecimal money(BigDecimal value) { return value.setScale(2,RoundingMode.HALF_UP); }
}
