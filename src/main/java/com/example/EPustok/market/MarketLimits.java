package com.example.EPustok.market;

/** Upper bounds for user-entered amounts, so prices, stock and order totals cannot overflow their columns. */
public final class MarketLimits {
    /** Highest price of one book or listing, in BDT. */
    public static final String MAX_PRICE = "1000000.00";
    /** Highest stock a seller can enter for one book. */
    public static final int MAX_STOCK = 1_000_000;

    /** Shown when a resale listing is saved without a category. */
    static final String CATEGORY_REQUIRED = "Choose a category for a used book you are selling.";

    private MarketLimits() {}
}
