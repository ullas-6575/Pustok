package com.example.EPustok.chat;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ExchangeChatImages extends JpaRepository<ExchangeChatImage, Long> {
    /** The image only when it belongs to this conversation, so a foreign id finds nothing. */
    Optional<ExchangeChatImage> findByIdAndConversationId(Long id, Long conversationId);
}
