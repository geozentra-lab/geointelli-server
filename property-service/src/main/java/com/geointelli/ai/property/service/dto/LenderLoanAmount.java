package com.geointelli.ai.property.service.dto;

import static java.lang.annotation.ElementType.ANNOTATION_TYPE;
import static java.lang.annotation.ElementType.CONSTRUCTOR;
import static java.lang.annotation.ElementType.FIELD;
import static java.lang.annotation.ElementType.METHOD;
import static java.lang.annotation.ElementType.PARAMETER;
import static java.lang.annotation.ElementType.TYPE_USE;
import static java.lang.annotation.RetentionPolicy.RUNTIME;

import java.lang.annotation.Documented;
import java.lang.annotation.Retention;
import java.lang.annotation.Target;
import jakarta.validation.Constraint;
import jakarta.validation.OverridesAttribute;
import jakarta.validation.Payload;
import jakarta.validation.ReportAsSingleViolation;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Positive;

/**
 * A requested, approved or funded USD amount of a lender application sent by a caller: positive, at most two decimals
 * and at most {@link #MAX} (inclusive). The limit is written only in {@link #MAX}; the annotations, the message and
 * the API description all read it. Null is valid, so an amount omitted from a partial update is not checked; the
 * service still requires requestedAmount and checks approved <= requested and funded <= approved.
 * <p>
 * A broken rule gives one violation per field with the whole rule as its message; the limit in it has thousands
 * separators of the request locale (a comma in English).
 */
@Documented
@Constraint(validatedBy = {})
@Target({METHOD, FIELD, ANNOTATION_TYPE, CONSTRUCTOR, PARAMETER, TYPE_USE})
@Retention(RUNTIME)
@ReportAsSingleViolation
@Positive
@Digits(integer = 16, fraction = 2) // the integer part fits the NUMERIC(18,2) columns; MAX is the real bound
@Max(LenderLoanAmount.MAX)
public @interface LenderLoanAmount {
    /** Largest accepted amount in USD, inclusive. The product owner's limit: change it only here. */
    long MAX = 100_000_000L;

    /** The rule for API descriptions, built from {@link #MAX}. */
    String DESCRIPTION = "USD amount: positive, at most two decimals and at most " + MAX + " (inclusive)";

    String message() default "must be positive, at most ${formatter.format('%,d', max)}, with at most two decimals";

    /** Only for the message, which cannot read {@link #MAX} directly; always {@link #MAX}, do not override. */
    @OverridesAttribute(constraint = Max.class, name = "value")
    long max() default MAX;

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};
}
