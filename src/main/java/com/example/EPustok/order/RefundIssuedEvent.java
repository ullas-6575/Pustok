package com.example.EPustok.order;

import java.util.UUID;

/** Published inside the transaction that records the refund of one seller's shipment. */
public record RefundIssuedEvent(UUID orderId, long sellerId) {}
