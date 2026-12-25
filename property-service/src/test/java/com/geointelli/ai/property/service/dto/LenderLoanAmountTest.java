package com.geointelli.ai.property.service.dto;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.hibernate.validator.HibernateValidator;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.validation.MessageInterpolatorFactory;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.context.support.StaticMessageSource;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;
import com.geointelli.ai.property.service.entity.LenderApplicationStage;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;

/** The amount rule on the create, update and import request bodies, checked with the real validator. */
class LenderLoanAmountTest {

    /** Message of every broken amount; the limit has English thousands separators. */
    static final String RULE = "must be positive, at most " + String.format(Locale.ENGLISH, "%,d", LenderLoanAmount.MAX)
        + ", with at most two decimals";

    private static final BigDecimal MAX = BigDecimal.valueOf(LenderLoanAmount.MAX);

    private static ValidatorFactory factory;
    private static Validator validator;

    @BeforeAll
    static void validator() {
        factory = factory(Locale.ENGLISH);
        validator = factory.getValidator();
    }

    @AfterAll
    static void close() {
        factory.close();
    }

    private static ValidatorFactory factory(Locale locale) {
        return Validation.byProvider(HibernateValidator.class).configure().defaultLocale(locale).buildValidatorFactory();
    }

    private static LenderApplicationCreateRequest create(BigDecimal amount) {
        return new LenderApplicationCreateRequest("Applicant", null, null, amount, "USD", null, null);
    }

    private static LenderApplicationImportRequest.Row row(BigDecimal requested, BigDecimal approved, BigDecimal funded) {
        return new LenderApplicationImportRequest.Row("A", "Applicant", null, null, requested, "USD",
            LenderApplicationStage.FUNDED, approved, funded, null, null, null, null);
    }

    /** Field and message of each violation, sorted, e.g. {@code requestedAmount: must be ...}. */
    private static List<String> violations(Object request) {
        Set<ConstraintViolation<Object>> violations = validator.validate(request);
        return violations.stream().map(violation -> violation.getPropertyPath() + ": " + violation.getMessage())
            .sorted().toList();
    }

    @Test
    void theLimitIsOneHundredMillionWithThousandsSeparatorsInTheMessage() {
        assertThat(LenderLoanAmount.MAX).isEqualTo(100_000_000L);
        assertThat(violations(create(new BigDecimal("99999999999999"))))
            .containsExactly("requestedAmount: must be positive, at most 100,000,000, with at most two decimals");
    }

    @Test
    void anAmountAboveTheLimitIsRejectedOnCreateUpdateAndImport() {
        BigDecimal tooHigh = new BigDecimal("99999999999999");
        assertThat(violations(create(tooHigh))).containsExactly("requestedAmount: " + RULE);

        var update = new LenderApplicationUpdateRequest();
        update.setRequestedAmount(tooHigh);
        update.setApprovedAmount(tooHigh);
        update.setFundedAmount(tooHigh);
        assertThat(violations(update))
            .containsExactly("approvedAmount: " + RULE, "fundedAmount: " + RULE, "requestedAmount: " + RULE);

        assertThat(violations(row(tooHigh, tooHigh, tooHigh)))
            .containsExactly("approvedAmount: " + RULE, "fundedAmount: " + RULE, "requestedAmount: " + RULE);
        assertThat(violations(row(BigDecimal.TEN, tooHigh, BigDecimal.ONE))).containsExactly("approvedAmount: " + RULE);
    }

    @Test
    void theLimitItselfIsAcceptedAndOneCentMoreIsNot() {
        assertThat(violations(create(MAX))).isEmpty();
        assertThat(violations(create(MAX.setScale(2)))).isEmpty();
        assertThat(violations(row(MAX, MAX, MAX))).isEmpty();
        assertThat(violations(create(MAX.add(new BigDecimal("0.01"))))).containsExactly("requestedAmount: " + RULE);
        assertThat(violations(create(MAX.add(BigDecimal.ONE)))).containsExactly("requestedAmount: " + RULE);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0.01", "1", "1.5", "1.50", "300000", "99999999.99"})
    void positiveAmountsWithAtMostTwoDecimalsUpToTheLimitAreValid(String amount) {
        assertThat(violations(create(new BigDecimal(amount)))).isEmpty();
    }

    // 1.500 counts as three decimals as written (like the other @Digits amounts of the API), not as 1.5
    @ParameterizedTest
    @ValueSource(strings = {"0", "0.00", "-1", "-0.01", "0.001", "1.234", "1.500", "100000000.001", "1e2000000",
        "1e-2000000", "10000000000000000"})
    void otherBrokenAmountsGiveOneViolationWithTheWholeRule(String amount) {
        assertThat(violations(create(new BigDecimal(amount)))).containsExactly("requestedAmount: " + RULE);
    }

    @Test
    void omittedAmountsAreNotChecked() {
        // A missing requestedAmount on create is reported by the service ("requestedAmount is required")
        assertThat(violations(create(null))).isEmpty();
        // A partial update without amounts, or one that explicitly sends null, stays valid here
        assertThat(violations(new LenderApplicationUpdateRequest())).isEmpty();
        var update = new LenderApplicationUpdateRequest();
        update.setNotes("Only notes");
        update.setRequestedAmount(null);
        assertThat(violations(update)).isEmpty();
        assertThat(violations(row(BigDecimal.TEN, null, null))).isEmpty();
    }

    @Test
    void theLimitInTheMessageFollowsTheLocale() {
        try (ValidatorFactory german = factory(Locale.GERMAN)) {
            var message = german.getValidator().validate(create(new BigDecimal("99999999999999")))
                .iterator().next().getMessage();
            assertThat(message).contains(String.format(Locale.GERMAN, "%,d", LenderLoanAmount.MAX));
        }
    }

    @Test
    void theApplicationsValidatorGivesTheSameMessageInTheRequestLocale() {
        // Wired like Spring Boot's validator: message source interpolation first, then the request locale
        try (var spring = new LocalValidatorFactoryBean()) {
            spring.setMessageInterpolator(new MessageInterpolatorFactory(new StaticMessageSource()).getObject());
            spring.afterPropertiesSet();
            LocaleContextHolder.setLocale(Locale.ENGLISH);
            assertThat(spring.validate(create(new BigDecimal("99999999999999"))))
                .extracting(violation -> violation.getPropertyPath() + ": " + violation.getMessage())
                .containsExactly("requestedAmount: " + RULE);
        } finally {
            LocaleContextHolder.resetLocaleContext();
        }
    }
}
