package com.example.EPustok.chat;

import java.util.List;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ExchangeChatMessages extends JpaRepository<ExchangeChatMessage, Long> {
    List<ExchangeChatMessage> findByConversationIdOrderByIdDesc(Long conversationId, Limit limit);
    List<ExchangeChatMessage> findByConversationIdAndIdLessThanOrderByIdDesc(Long conversationId, Long id, Limit limit);
}
