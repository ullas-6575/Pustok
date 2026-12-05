package com.example.EPustok.market;

import java.math.BigDecimal;
import java.util.Comparator;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * Picks the commission strategy for a resale: of those that apply, the one with the highest rate. The seller chooses
 * the category of a used book, so a category rate can raise the commission but never lower it below the flat rate.
 */
@Component
public class CommissionPolicy {
    private final List<CommissionStrategy> strategies;

    public CommissionPolicy(List<CommissionStrategy> strategies) {
        this.strategies = List.copyOf(strategies);
    }

    public Commission forSale(BigDecimal salePrice, String category) {
        return strategies.stream()
                .filter(strategy -> strategy.appliesTo(category))
                .map(strategy -> strategy.commissionOn(salePrice, category))
                .max(Comparator.comparing(Commission::ratePercent))
                .orElseThrow(() -> new IllegalStateException("No commission strategy applies"));
    }
}
