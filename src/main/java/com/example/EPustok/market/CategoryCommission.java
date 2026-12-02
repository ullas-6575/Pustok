package com.example.EPustok.market;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * A rate per book category, configured as "Name=percent,Name=percent". Names match category names ignoring case.
 * It applies only to categories that are listed, and takes effect only when it is above the flat rate.
 */
@Component
public class CategoryCommission implements CommissionStrategy {
    private static final String SETTING = "market.commission.category-rates";

    private final Map<String, BigDecimal> rates = new HashMap<>();

    public CategoryCommission(@Value("${" + SETTING + ":}") String configured) {
        for (String entry : configured.split(",")) {
            if (entry.isBlank()) {
                continue;
            }
            int split = entry.lastIndexOf('=');
            if (split < 0 || entry.substring(0, split).isBlank()) {
                throw new IllegalArgumentException(SETTING + ": expected Name=percent but got '" + entry + "'");
            }
            String name = key(entry.substring(0, split));
            if (rates.put(name, CommissionStrategy.requireRate(entry.substring(split + 1), SETTING)) != null) {
                throw new IllegalArgumentException(SETTING + ": category '" + name + "' is listed twice");
            }
        }
    }

    @Override
    public boolean appliesTo(String category) {
        return category != null && rates.containsKey(key(category));
    }

    @Override
    public BigDecimal ratePercent(String category) {
        if (!appliesTo(category)) {
            throw new IllegalStateException("No commission rate is configured for this category");
        }
        return rates.get(key(category));
    }

    private static String key(String name) {
        return name.trim().toLowerCase(Locale.ROOT);
    }
}
