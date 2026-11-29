package com.example.EPustok.market;

/**
 * What the marketplace needs from chat. The chat module implements it, so market does not depend on chat
 * (chat already depends on market for listings).
 */
public interface ExchangeChats {
    /** Opens, or creates, the chat between the listing's owner and this offerer. Returns the conversation id. */
    long openOrGet(String offererEmail, long listingId);
}
