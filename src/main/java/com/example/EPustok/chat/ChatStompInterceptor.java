package com.example.EPustok.chat;

import java.security.Principal;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.MessageDeliveryException;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.messaging.SessionDisconnectEvent;

/**
 * STOMP-level authorization for the chat broker. Everything is denied unless listed here.
 *
 * Inbound (client to server): only CONNECT/STOMP, SUBSCRIBE, UNSUBSCRIBE, SEND, DISCONNECT and heartbeats. A client
 * MESSAGE frame (which the broker would route like a server message) and every other frame is refused. SUBSCRIBE is
 * allowed only to exactly /topic/chat/{id} for a participant, or to the user's own error queue; Ant patterns such as
 * /topic/** never match. SEND is allowed only to exactly /app/chat/{id} (the service re-checks participation).
 * Every frame except DISCONNECT and heartbeats requires a token that is unexpired and not revoked, for an account
 * that is enabled and still has the token's version.
 *
 * Outbound (server to client): a MESSAGE frame is delivered only to a session that still passes the token and
 * account check, and only on a chat topic it participates in or on its own error queue.
 */
@Component
public class ChatStompInterceptor {
    /** Subscription destination for send errors, as the client names it. */
    static final String ERROR_SUBSCRIPTION = "/user/queue/errors";
    /** Destination of the same queue on the outbound channel; the session id is appended. */
    private static final String ERROR_QUEUE_PREFIX = "/queue/errors-user";
    private static final Pattern CHAT_TOPIC = Pattern.compile("/topic/chat/([1-9]\\d{0,17})");
    private static final Pattern CHAT_SEND = Pattern.compile("/app/chat/[1-9]\\d{0,17}");
    private static final String ACTIVE_SESSION_SQL =
            "select exists(select 1 from identity_users u where lower(u.email) = lower(?) and u.enabled "
                    + "and u.token_version = ? "
                    + "and not exists(select 1 from identity_revoked_tokens r where r.token_id = ?))";

    private final ChatService chatService;
    private final JdbcTemplate jdbc;
    /** Session id to token details, filled from authorized inbound frames so outbound frames can be checked. */
    private final Map<String, Authorization> sessions = new ConcurrentHashMap<>();

    public ChatStompInterceptor(ChatService chatService, JdbcTemplate jdbc) {
        this.chatService = chatService;
        this.jdbc = jdbc;
    }

    public ChannelInterceptor inboundInterceptor() {
        return new ChannelInterceptor() {
            @Override
            public Message<?> preSend(Message<?> message, MessageChannel channel) {
                return checkInbound(message);
            }
        };
    }

    public ChannelInterceptor outboundInterceptor() {
        return new ChannelInterceptor() {
            @Override
            public Message<?> preSend(Message<?> message, MessageChannel channel) {
                return filterOutbound(message);
            }
        };
    }

    @EventListener
    public void onSessionDisconnect(SessionDisconnectEvent event) {
        String sessionId = event.getSessionId();
        if (sessionId != null) {
            sessions.remove(sessionId);
        }
    }

    private Message<?> checkInbound(Message<?> message) {
        StompHeaderAccessor accessor = StompHeaderAccessor.wrap(message);
        StompCommand command = accessor.getCommand();
        String sessionId = accessor.getSessionId();
        if (command == null) {
            // No STOMP command: a heartbeat, or the DISCONNECT the server creates when a socket closes.
            SimpMessageType type = accessor.getMessageType();
            if (type == SimpMessageType.HEARTBEAT) {
                return message;
            }
            if (type == SimpMessageType.DISCONNECT) {
                forget(sessionId);
                return message;
            }
            throw deny("This frame is not allowed.");
        }
        switch (command) {
            case DISCONNECT -> {
                forget(sessionId);
                return message;
            }
            case CONNECT, STOMP, SUBSCRIBE, UNSUBSCRIBE, SEND -> {
                // Checked below.
            }
            default -> throw deny("This frame is not allowed.");
        }

        Authorization auth = authorizationOf(accessor.getSessionAttributes());
        Principal user = accessor.getUser();
        if (sessionId == null || auth == null || user == null || !auth.email().equalsIgnoreCase(user.getName())
                || !isActive(auth)) {
            throw deny("Your chat session has ended. Sign in again.");
        }

        String destination = accessor.getDestination();
        if (command == StompCommand.SEND && (destination == null || !CHAT_SEND.matcher(destination).matches())) {
            throw deny("This destination is not allowed.");
        }
        if (command == StompCommand.SUBSCRIBE && !ERROR_SUBSCRIPTION.equals(destination)
                && !isOwnChatTopic(auth, destination)) {
            throw deny("You do not have access to this chat.");
        }
        sessions.put(sessionId, auth);
        return message;
    }

    private Message<?> filterOutbound(Message<?> message) {
        SimpMessageHeaderAccessor accessor = SimpMessageHeaderAccessor.wrap(message);
        if (accessor.getMessageType() != SimpMessageType.MESSAGE) {
            return message;
        }
        String sessionId = accessor.getSessionId();
        Authorization auth = sessionId == null ? null : sessions.get(sessionId);
        if (auth == null || !isActive(auth)) {
            return null; // Returning null drops the message for this subscriber.
        }
        String destination = accessor.getDestination();
        if ((ERROR_QUEUE_PREFIX + sessionId).equals(destination) || isOwnChatTopic(auth, destination)) {
            return message;
        }
        return null;
    }

    /** True only for exactly /topic/chat/{id} of a conversation the account takes part in. */
    private boolean isOwnChatTopic(Authorization auth, String destination) {
        if (destination == null) {
            return false;
        }
        Matcher topic = CHAT_TOPIC.matcher(destination);
        return topic.matches() && chatService.isParticipant(auth.email(), Long.parseLong(topic.group(1)));
    }

    private boolean isActive(Authorization auth) {
        if (auth.expiresAt() == null || !auth.expiresAt().isAfter(Instant.now())) {
            return false;
        }
        return Boolean.TRUE.equals(jdbc.queryForObject(
                ACTIVE_SESSION_SQL, Boolean.class, auth.email(), auth.tokenVersion(), auth.jti()));
    }

    private void forget(String sessionId) {
        if (sessionId != null) {
            sessions.remove(sessionId);
        }
    }

    private static Authorization authorizationOf(Map<String, Object> attributes) {
        if (attributes == null) {
            return null;
        }
        if (attributes.get(ChatHandshakeInterceptor.JTI_ATTRIBUTE) instanceof String id
                && attributes.get(ChatHandshakeInterceptor.EXPIRES_AT_ATTRIBUTE) instanceof Instant expiry
                && attributes.get(ChatHandshakeInterceptor.EMAIL_ATTRIBUTE) instanceof String email
                && attributes.get(ChatHandshakeInterceptor.TOKEN_VERSION_ATTRIBUTE) instanceof Integer version) {
            return new Authorization(id, expiry, email, version);
        }
        return null;
    }

    private static MessageDeliveryException deny(String reason) {
        return new MessageDeliveryException(reason);
    }

    private record Authorization(String jti, Instant expiresAt, String email, int tokenVersion) {}
}
