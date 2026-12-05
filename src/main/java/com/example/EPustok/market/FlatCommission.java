package com.example.EPustok.market;

import java.math.BigDecimal;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class FlatCommission implements CommissionStrategy {
    private static final String SETTING = "market.commission.flat-rate";

    private final BigDecimal rate;

    public FlatCommission(@Value("${" + SETTING + ":5}") String configured) {
        this.rate = CommissionStrategy.requireRate(configured, SETTING);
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
