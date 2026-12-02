package com.example.EPustok.chat;

import jakarta.persistence.*;
import java.time.Instant;
import lombok.Getter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** One photo shared in an exchange chat. Written together with the message that carries it. */
@Entity
@Table(name = "exchange_chat_image")
@Getter
public class ExchangeChatImage {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "conversation_id", nullable = false, updatable = false)
    private Long conversationId;

    @Column(name = "uploader_id", nullable = false, updatable = false)
    private Long uploaderId;

    @Column(name = "content_type", nullable = false, length = 20, updatable = false)
    private String contentType;

    @Column(nullable = false, updatable = false)
    private int size;

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(nullable = false, updatable = false)
    private byte[] data;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    protected ExchangeChatImage() {}

    public ExchangeChatImage(Long conversationId, Long uploaderId, String contentType, byte[] data) {
        this.conversationId = conversationId;
        this.uploaderId = uploaderId;
        this.contentType = contentType;
        this.data = data;
        this.size = data.length;
    }
}
