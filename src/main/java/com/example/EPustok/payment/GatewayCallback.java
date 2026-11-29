package com.example.EPustok.payment;

import java.math.BigDecimal;

/**
 * A callback whose signature has been verified: what the gateway says happened to one payment attempt.
 *
 * @param attempt       the payment version the gateway page was opened for
 * @param transactionId the gateway's reference, present for SUCCESS only
 */
public record GatewayCallback(String gateway, long attempt, BigDecimal amount, Outcome outcome, String transactionId) {
    public enum Outcome { SUCCESS, FAILURE, CANCEL }
}
