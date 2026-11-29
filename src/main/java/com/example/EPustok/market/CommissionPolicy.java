package com.example.EPustok.market;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import org.springframework.stereotype.Component;

@Component
public class CommissionPolicy {
    private final List<CommissionStrategy> strategies;

    public CommissionPolicy(List<CommissionStrategy> strategies) {
        this.strategies = List.copyOf(strategies);
    }

    public Commission forSale(BigDecimal salePrice, String category) {
        BigDecimal rate = strategies.stream()
                .filter(strategy -> strategy.appliesTo(category))
                .map(strategy -> strategy.ratePercent(category))
                .max(BigDecimal::compareTo)
                .orElseThrow(() -> new IllegalStateException("No commission rate is configured"));
        BigDecimal amount = salePrice.multiply(rate).divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP);
        return new Commission(rate, amount);
    }
}
