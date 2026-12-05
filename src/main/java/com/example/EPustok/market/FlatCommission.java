package com.example.EPustok.market;

import java.math.BigDecimal;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** One rate for every resale. It applies to any category and to none, so it is also the minimum. */
@Component
public class FlatCommission implements CommissionStrategy {
    private static final String SETTING = "market.commission.flat-rate-percent";

    private final BigDecimal rate;

    public FlatCommission(@Value("${" + SETTING + ":5}") String ratePercent) {
        this.rate = CommissionStrategy.requireRate(ratePercent, SETTING);
    }

    @Override
    public boolean appliesTo(String category) {
        return true;
    }

    @Override
    public BigDecimal ratePercent(String category) {
        return rate;
    }
}
