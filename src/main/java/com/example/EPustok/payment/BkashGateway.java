package com.example.EPustok.payment;

/** SIMULATED bKash: no network call, no credentials, no money. See SimulatedGateway. */
public class BkashGateway extends SimulatedGateway {
    BkashGateway(CallbackSigner signer) {
        super(signer);
    }

    @Override
    public String name() {
        return "BKASH";
    }

    @Override
    public String displayName() {
        return "bKash";
    }
}
