package com.example.EPustok.market;

import java.math.BigDecimal;

/** Commission on one resale: the rate used and the amount, as stored on the order item. */
public record Commission(BigDecimal ratePercent, BigDecimal amount) {}
