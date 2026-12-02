package com.example.EPustok.chat;

import jakarta.persistence.*;
import java.time.Instant;
import lombok.Getter;

@Entity
@Table(name = "exchange_chat_message")
@Getter
public class ExchangeChatMessage {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "conversation_id", nullable = false)
    private Long conversationId;

    @Column(name = "sender_id", nullable = false)
    private Long senderId;

    @Column(nullable = false, length = 1000)
    private String content;

    @Column(name = "sent_at", nullable = false, updatable = false)
    private Instant sentAt = Instant.now();

    /** The photo sent with this message, or null for a text message. */
    @Column(name = "image_id", updatable = false)
    private Long imageId;

    protected ExchangeChatMessage() {}

    public ExchangeChatMessage(Long conversationId, Long senderId, String content) {
        this.conversationId = conversationId;
        this.senderId = senderId;
        this.content = content;
    }

    /** A message that carries a photo. The caption may be empty. */
    public ExchangeChatMessage(Long conversationId, Long senderId, String content, Long imageId) {
        this(conversationId, senderId, content);
        this.imageId = imageId;
    }
}
