package com.example.EPustok.chat;

import com.example.EPustok.market.ExchangeChats;
import org.springframework.stereotype.Component;

/**
 * Implements the marketplace's chat port. It is a separate bean so the call goes through the ChatService proxy
 * and keeps that method's own transaction settings.
 */
@Component
class ChatExchangeAdapter implements ExchangeChats {
    private final ChatService chat;

    ChatExchangeAdapter(ChatService chat) {
        this.chat = chat;
    }

    @Override
    public long openOrGet(String offererEmail, long listingId) {
        return chat.openOrGetConversation(offererEmail, listingId).getId();
    }
}
