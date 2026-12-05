package com.example.EPustok.market;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Strategy pattern: how the marketplace commission on a resale is worked out. CommissionPolicy uses the applicable
 * strategy with the highest rate. The commission is taken out of the sale price, so it never changes what the buyer
 * pays.
 */
public interface CommissionStrategy {
    BigDecimal HUNDRED = new BigDecimal("100");

    /** Whether this strategy decides the commission for a book of this category. category is null when none is set. */
    boolean appliesTo(String category);

    /** Rate in percent, 0 to 100, with at most two decimals. Only meaningful when appliesTo(category) is true. */
    BigDecimal ratePercent(String category);

    /** Commission on the sale price, in money: two decimals, rounded HALF_UP. */
    default Commission commissionOn(BigDecimal salePrice, String category) {
        BigDecimal rate = ratePercent(category);
        BigDecimal amount = salePrice.multiply(rate).divide(HUNDRED, 2, RoundingMode.HALF_UP);
        return new Commission(rate, amount);
    }

    /** Checks a configured rate, so a bad setting stops startup instead of mispricing a sale. */
    static BigDecimal requireRate(String value, String setting) {
        BigDecimal rate;
        try {
            rate = new BigDecimal(value.trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(setting + ": '" + value + "' is not a number");
        }
        if (rate.signum() < 0 || rate.compareTo(HUNDRED) > 0 || rate.stripTrailingZeros().scale() > 2) {
            throw new IllegalArgumentException(setting + ": a rate must be 0 to 100 with at most two decimals");
        }
        return rate.setScale(2, RoundingMode.UNNECESSARY);
    }
}
