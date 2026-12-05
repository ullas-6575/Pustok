package com.example.EPustok.market;

import java.math.BigDecimal;

public interface CommissionStrategy {
    boolean appliesTo(String category);

    BigDecimal ratePercent(String category);

    static BigDecimal requireRate(String rate, String setting) {
        BigDecimal value;
        try {
            value = new BigDecimal(rate.trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(setting + ": expected a percentage between 0 and 100", e);
        }
        if (value.signum() < 0 || value.compareTo(BigDecimal.valueOf(100)) > 0) {
            throw new IllegalArgumentException(setting + ": percentage must be between 0 and 100");
        }
        return value;
    }
}
