package com.example.EPustok.payment;

/** SIMULATED Nagad: no network call, no credentials, no money. See SimulatedGateway. */
public class NagadGateway extends SimulatedGateway {
    NagadGateway(CallbackSigner signer) {
        super(signer);
    }

    @Override
    public String name() {
        return "NAGAD";
    }

    @Override
    public String displayName() {
        return "Nagad";
    }
}
