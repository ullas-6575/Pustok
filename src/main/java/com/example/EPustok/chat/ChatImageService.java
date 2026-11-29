package com.example.EPustok.chat;

import com.example.EPustok.identity.AuthRateLimiter;
import com.example.EPustok.identity.User;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * Photos in exchange chats. Only the two participants of a conversation can send or see its photos. Anyone else gets
 * the same 404 as for a conversation or image that does not exist, so the response never shows that one exists.
 */
@Service
@Transactional
public class ChatImageService {
    /** Hard ceiling of exchange_chat_image.size. The configured limit must not be above it. */
    static final long DATABASE_CEILING = 8L * 1024 * 1024;
    static final int MAX_CAPTION = 1000;

    /** A stored photo as served to a participant. */
    public record StoredImage(String contentType, byte[] bytes) {}

    private final ExchangeConversations conversations;
    private final ExchangeChatMessages messages;
    private final ExchangeChatImages images;
    private final ChatService chat;
    private final AuthRateLimiter limiter;
    private final long maxBytes;
    private final int maxPerHour;

    public ChatImageService(
            ExchangeConversations conversations,
            ExchangeChatMessages messages,
            ExchangeChatImages images,
            ChatService chat,
            AuthRateLimiter limiter,
            @Value("${chat.image.max-bytes:3145728}") long maxBytes,
            @Value("${chat.image.max-per-hour:20}") int maxPerHour) {
        if (maxBytes < 1 || maxBytes > DATABASE_CEILING) {
            throw new IllegalArgumentException("chat.image.max-bytes must be between 1 and " + DATABASE_CEILING);
        }
        if (maxPerHour < 1) {
            throw new IllegalArgumentException("chat.image.max-per-hour must be at least 1");
        }
        this.conversations = conversations;
        this.messages = messages;
        this.images = images;
        this.chat = chat;
        this.limiter = limiter;
        this.maxBytes = maxBytes;
        this.maxPerHour = maxPerHour;
    }

    /** The largest accepted upload in bytes, shown to the reader before sending. */
    public long maxBytes() {
        return maxBytes;
    }

    /**
     * Checks the upload, stores the photo and a message that carries it, in one transaction. The caption is optional and
     * becomes the message text. The caller broadcasts the returned message on the conversation topic.
     */
    public ChatService.ChatMessageView send(String email, long conversationId, byte[] upload, String rawCaption) {
        User sender = chat.requireUser(email);
        if (!sender.isEnabled()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "This account is disabled.");
        }
        participantConversation(sender, conversationId);
        String caption = rawCaption == null ? "" : rawCaption.trim();
        if (caption.length() > MAX_CAPTION) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Caption must be 1000 characters or fewer.");
        }
        // Counted before the file is looked at, so refused uploads count too.
        if (limiter.chatImageLimitReached(sender.getId(), conversationId, maxPerHour)) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,
                    "You have shared too many photos in this chat. Try again later.");
        }
        ChatImageProcessor.Processed photo = ChatImageProcessor.process(upload, maxBytes);
        ExchangeChatImage image = images.save(
                new ExchangeChatImage(conversationId, sender.getId(), photo.contentType(), photo.bytes()));
        ExchangeChatMessage message = messages.save(
                new ExchangeChatMessage(conversationId, sender.getId(), caption, image.getId()));
        return chat.toView(message, sender.getName());
    }

    /** The photo, for a participant of the conversation it was sent in. Anyone else gets the same 404 as a missing one. */
    @Transactional(readOnly = true)
    public StoredImage image(String email, long conversationId, long imageId) {
        User viewer = chat.requireUser(email);
        participantConversation(viewer, conversationId);
        ExchangeChatImage image = images.findByIdAndConversationId(imageId, conversationId)
                .orElseThrow(ChatImageService::notFound);
        return new StoredImage(image.getContentType(), image.getData());
    }

    private ExchangeConversation participantConversation(User user, long conversationId) {
        return conversations.findById(conversationId)
                .filter(conversation -> conversation.includesUser(user.getId()))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Conversation not found"));
    }

    private static ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Image not found");
    }
}
