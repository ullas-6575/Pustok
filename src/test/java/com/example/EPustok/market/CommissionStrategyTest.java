package com.example.EPustok.market;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class CommissionStrategyTest {

    private static BigDecimal money(String value) {
        return new BigDecimal(value);
    }

    @Test void flatCommissionAppliesTheSameRateWithOrWithoutACategory() {
        var flat = new FlatCommission("5");

        assertTrue(flat.appliesTo(null));
        assertEquals(new Commission(money("5.00"), money("10.00")), flat.commissionOn(money("200.00"), null));
        assertEquals(new Commission(money("5.00"), money("10.00")), flat.commissionOn(money("200.00"), "Fiction"));
    }

    @ParameterizedTest
    @CsvSource({
            "10.10, 5,   0.51",   // 0.505 rounds half up
            "10.30, 5,   0.52",   // 0.515 rounds half up, not to even
            "10.08, 5,   0.50",   // 0.504 rounds down
            "0.01,  5,   0.00",
            "99.99, 2.5, 2.50",
            "80.00, 0,   0.00",
            "80.00, 100, 80.00"})
    void amountIsRoundedHalfUpToTwoDecimals(String price, String rate, String expected) {
        assertEquals(money(expected), new FlatCommission(rate).commissionOn(money(price), null).amount());
    }

    @Test void categoryCommissionMatchesNamesIgnoringCaseAndSpaces() {
        var category = new CategoryCommission(" Textbooks = 3 , Science Fiction=8.5,");

        assertTrue(category.appliesTo("textbooks"));
        assertTrue(category.appliesTo("SCIENCE FICTION"));
        assertFalse(category.appliesTo("Poetry"));
        assertFalse(category.appliesTo(null));
        assertEquals(new Commission(money("8.50"), money("8.50")),
                category.commissionOn(money("100.00"), "Science Fiction"));
        assertThrows(IllegalStateException.class, () -> category.ratePercent("Poetry"));
    }

    @Test void policyUsesAHigherCategoryRateAndOtherwiseTheFlatRate() {
        var policy = new CommissionPolicy(List.of(new CategoryCommission("Textbooks=15"), new FlatCommission("10")));

        assertEquals(money("15.00"), policy.forSale(money("100.00"), "Textbooks").amount());
        assertEquals(money("10.00"), policy.forSale(money("100.00"), "Poetry").amount());
        assertEquals(money("10.00"), policy.forSale(money("100.00"), null).amount());
    }

    /** The seller picks the category, so picking a cheap one must not lower the commission. */
    @Test void aCategoryRateNeverLowersTheCommissionWhateverTheOrderOfTheStrategies() {
        var category = new CategoryCommission("Textbooks=3,Gifts=0");
        var flat = new FlatCommission("10");
        for (var strategies : List.of(List.<CommissionStrategy>of(category, flat), List.<CommissionStrategy>of(flat, category))) {
            var policy = new CommissionPolicy(strategies);
            assertEquals(new Commission(money("10.00"), money("10.00")), policy.forSale(money("100.00"), "Textbooks"));
            assertEquals(new Commission(money("10.00"), money("10.00")), policy.forSale(money("100.00"), "Gifts"));
        }
    }

    @Test void noCategoryRatesMeansEverySaleIsFlat() {
        var policy = new CommissionPolicy(List.of(new CategoryCommission(""), new FlatCommission("5")));

        assertEquals(money("5.00"), policy.forSale(money("100.00"), "Textbooks").ratePercent());
    }

    @ParameterizedTest
    @ValueSource(strings = {"-1", "100.01", "2.555", "five", ""})
    void invalidFlatRateStopsStartup(String rate) {
        assertThrows(IllegalArgumentException.class, () -> new FlatCommission(rate));
    }

    @ParameterizedTest
    @ValueSource(strings = {"Textbooks", "=5", "Textbooks=abc", "Textbooks=101", "A=1,a=2"})
    void invalidCategoryRatesStopStartup(String configured) {
        assertThrows(IllegalArgumentException.class, () -> new CategoryCommission(configured));
    }
}
