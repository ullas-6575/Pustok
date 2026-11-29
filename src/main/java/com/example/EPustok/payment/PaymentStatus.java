package com.example.EPustok.payment;

/** REFUNDED: everything that was collected has been given back. A partly refunded payment stays COMPLETED. */
public enum PaymentStatus { PENDING, COMPLETED, FAILED, REFUNDED }
