package com.example.EPustok.payment;

/** The result of a gateway refund call. reference is set only for ACCEPTED. */
public record RefundResult(Outcome outcome, String reference) {
    public enum Outcome {
        /** The gateway accepted the refund. */
        ACCEPTED,
        /** The gateway cannot pay this back: somebody has to return the money outside the application. */
        MANUAL,
        /** The gateway refused or failed. Nothing may be recorded. */
        REFUSED
    }

    public static RefundResult accepted(String reference) {
        return new RefundResult(Outcome.ACCEPTED, reference);
    }

    public static RefundResult manual() {
        return new RefundResult(Outcome.MANUAL, null);
    }

    public static RefundResult refused() {
        return new RefundResult(Outcome.REFUSED, null);
    }
}
