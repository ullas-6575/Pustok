package com.example.EPustok.order;

import java.util.UUID;

/**
 * Published inside the transaction that records a failed delivery or a returned parcel. status is DELIVERY_FAILED or
 * RETURNED.
 */
public record ShipmentProblemEvent(UUID orderId, long sellerId, OrderState status) {}
