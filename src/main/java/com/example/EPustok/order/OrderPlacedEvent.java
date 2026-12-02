package com.example.EPustok.order;

import java.util.UUID;

/** Published inside the checkout transaction when a new order is written. A replayed checkout publishes nothing. */
public record OrderPlacedEvent(UUID orderId) {}
