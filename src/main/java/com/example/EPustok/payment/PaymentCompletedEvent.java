package com.example.EPustok.payment;

import java.util.UUID;

/**
 * Published inside the transaction that completes an order's payment: an immediate gateway success, an admin
 * confirmation, or cash on delivery collected at delivery.
 */
public record PaymentCompletedEvent(UUID orderId) {}
