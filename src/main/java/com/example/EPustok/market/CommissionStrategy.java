package com.example.EPustok.market;

import java.math.BigDecimal;
import java.math.RoundingMode;

public interface CommissionStrategy {
    boolean appliesTo(String category);

    BigDecimal ratePercent(String category);

    default Commission commissionOn(BigDecimal salePrice, String category) {
        BigDecimal rate = ratePercent(category).setScale(2, RoundingMode.UNNECESSARY);
        BigDecimal amount = salePrice.multiply(rate).divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP);
        return new Commission(rate, amount);
    }

    static BigDecimal requireRate(String rate, String setting) {
        BigDecimal value;
        try {
            value = new BigDecimal(rate.trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(setting + ": expected a percentage between 0 and 100", e);
        }
        if (value.signum() < 0 || value.compareTo(BigDecimal.valueOf(100)) > 0 || value.scale() > 2) {
            throw new IllegalArgumentException(setting + ": percentage must be between 0 and 100");
        }
        return value.setScale(2, RoundingMode.UNNECESSARY);
    }
}
