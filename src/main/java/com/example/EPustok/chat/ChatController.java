package com.example.EPustok.chat;

import com.example.EPustok.identity.User;
import com.example.EPustok.market.ResellListing;
import com.example.EPustok.market.ResellListings;
import java.security.Principal;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.messaging.handler.annotation.DestinationVariable;
import org.springframework.messaging.handler.annotation.MessageExceptionHandler;
import org.springframework.messaging.handler.annotation.MessageMapping;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.messaging.simp.annotation.SendToUser;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * Handles 2-user exchange negotiation chat views and real-time STOMP WebSocket messaging.
 * Frame and destination access is enforced by {@link ChatStompInterceptor}; SEND access also by
 * {@link ChatService#sendMessage}.
 */
@Controller
public class ChatController {
    static final String SEND_FAILED = "Your message could not be sent. Try again.";
    private static final Logger log = LoggerFactory.getLogger(ChatController.class);

    private final ChatService chatService;
    private final ResellListings listings;
    private final SimpMessagingTemplate messagingTemplate;
    private final ChatImageService images;

    public ChatController(
            ChatService chatService,
            ResellListings listings,
            SimpMessagingTemplate messagingTemplate,
            ChatImageService images) {
        this.chatService = chatService;
        this.listings = listings;
        this.messagingTemplate = messagingTemplate;
        this.images = images;
    }

    public record ChatPayload(String content) {}

    public record ChatError(String message, String content) {}

    public record ConversationSummary(
            Long id,
            Long listingId,
            String bookTitle,
            String desiredBook,
            String listingStatus,
            String peerName) {}

    @PostMapping("/chat/exchange/{listingId}")
    public String startExchangeChat(Authentication authentication, @PathVariable long listingId, RedirectAttributes flash) {
        try {
            ExchangeConversation conversation = chatService.openOrGetConversation(authentication.getName(), listingId);
            return "redirect:/chat/" + conversation.getId();
        } catch (ResponseStatusException e) {
            flash.addFlashAttribute("message", e.getReason() != null ? e.getReason() : "This chat could not be opened.");
            return "redirect:/catalog?type=exchange";
        }
    }

    @GetMapping("/chat")
    public String inbox(Authentication authentication, Model model) {
        User currentUser = chatService.requireUser(authentication.getName());
        List<ConversationSummary> summaries = buildSummaries(currentUser, chatService.userConversations(authentication.getName()));
        String email = authentication.getName();

        model.addAttribute("conversations", summaries);
        model.addAttribute("activeConversation", null);
        model.addAttribute("activeListing", null);
        model.addAttribute("peerName", null);
        model.addAttribute("messages", List.of());
        model.addAttribute("currentUserId", currentUser.getId());
        model.addAttribute("currentUserName", currentUser.getName());
        model.addAttribute("displayName", email.contains("@") ? email.substring(0, email.indexOf('@')) : email);
        return "chat";
    }

    @GetMapping("/chat/{conversationId}")
    public String conversation(
            Authentication authentication,
            @PathVariable long conversationId,
            Model model) {
        User currentUser = chatService.requireUser(authentication.getName());
        ExchangeConversation active = chatService.getAuthorizedConversation(authentication.getName(), conversationId);
        ResellListing activeListing = listings.findById(active.getListingId()).orElse(null);

        Long peerId = peerOf(active, currentUser.getId());
        String peerName = chatService.displayNames(List.of(peerId)).getOrDefault(peerId, "Reader");

        List<ConversationSummary> summaries = buildSummaries(currentUser, chatService.userConversations(authentication.getName()));
        String email = authentication.getName();

        model.addAttribute("conversations", summaries);
        model.addAttribute("activeConversation", active);
        model.addAttribute("activeListing", activeListing);
        model.addAttribute("peerName", peerName);
        List<ChatService.ChatMessageView> messages = chatService.history(authentication.getName(), conversationId);
        model.addAttribute("messages", messages);
        model.addAttribute("historyPageSize", ChatService.HISTORY_PAGE_SIZE);
        model.addAttribute("hasEarlierMessages", messages.size() == ChatService.HISTORY_PAGE_SIZE);
        model.addAttribute("imageMaxBytes", images.maxBytes());
        model.addAttribute("currentUserId", currentUser.getId());
        model.addAttribute("currentUserName", currentUser.getName());
        model.addAttribute("isListingOwner", active.getOwnerId().equals(currentUser.getId()));
        model.addAttribute("displayName", email.contains("@") ? email.substring(0, email.indexOf('@')) : email);
        return "chat";
    }

    /**
     * One page of history as JSON, oldest first: the newest messages, or those older than the message id in
     * {@code before}. The page uses it to load earlier messages and to re-sync after a WebSocket reconnect.
     */
    @GetMapping(value = "/chat/{conversationId}/messages", produces = MediaType.APPLICATION_JSON_VALUE)
    @ResponseBody
    public List<ChatService.ChatMessageView> messages(
            Authentication authentication,
            @PathVariable long conversationId,
            @RequestParam(required = false) Long before) {
        return chatService.history(authentication.getName(), conversationId, before);
    }

    @MessageMapping("/chat/{conversationId}")
    public void handleMessage(
            @DestinationVariable long conversationId,
            @Payload ChatPayload payload,
            Principal principal) {
        if (principal == null || payload == null) {
            return;
        }
        ChatService.ChatMessageView saved;
        try {
            saved = chatService.sendMessage(principal.getName(), conversationId, payload.content());
        } catch (ResponseStatusException e) {
            throw new ChatSendException(e.getReason() != null ? e.getReason() : SEND_FAILED, payload.content(), e);
        } catch (RuntimeException e) {
            log.error("Could not store a message for conversation {}", conversationId, e);
            throw new ChatSendException(SEND_FAILED, payload.content(), e);
        }
        messagingTemplate.convertAndSend("/topic/chat/" + conversationId, saved);
    }

    /** Tells only the sending session why its message was not accepted. */
    @MessageExceptionHandler
    @SendToUser(destinations = "/queue/errors", broadcast = false)
    public ChatError sendRejected(ChatSendException e) {
        return new ChatError(e.getMessage(), e.getContent());
    }

    /** Anything else, for example a body that is not valid JSON. No internal detail is sent. */
    @MessageExceptionHandler(Exception.class)
    @SendToUser(destinations = "/queue/errors", broadcast = false)
    public ChatError sendFailed(Exception e) {
        log.warn("Chat message handling failed: {}", e.getClass().getSimpleName());
        return new ChatError(SEND_FAILED, null);
    }

    private List<ConversationSummary> buildSummaries(User currentUser, List<ExchangeConversation> list) {
        if (list.isEmpty()) {
            return List.of();
        }
        Set<Long> peerIds = list.stream()
                .map(conv -> peerOf(conv, currentUser.getId()))
                .collect(Collectors.toSet());
        Set<Long> listingIds = list.stream()
                .map(ExchangeConversation::getListingId)
                .collect(Collectors.toSet());
        Map<Long, String> userNames = chatService.displayNames(peerIds);
        Map<Long, ResellListing> listingMap = listings.findAllById(listingIds).stream()
                .collect(Collectors.toMap(ResellListing::getId, l -> l, (a, b) -> a));

        return list.stream().map(conv -> {
            ResellListing listing = listingMap.get(conv.getListingId());
            Long peerId = peerOf(conv, currentUser.getId());
            return new ConversationSummary(
                    conv.getId(),
                    conv.getListingId(),
                    listing != null ? listing.getTitle() : "Book #" + conv.getListingId(),
                    listing != null && listing.getDesiredBook() != null ? listing.getDesiredBook() : "Open to offers",
                    listing != null ? listing.getStatus() : "AVAILABLE",
                    userNames.getOrDefault(peerId, "Reader"));
        }).toList();
    }

    private static Long peerOf(ExchangeConversation conv, Long currentUserId) {
        return conv.getOwnerId().equals(currentUserId) ? conv.getOffererId() : conv.getOwnerId();
    }
}
