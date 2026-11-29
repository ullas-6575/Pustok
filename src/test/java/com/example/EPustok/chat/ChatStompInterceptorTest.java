package com.example.EPustok.chat;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageDeliveryException;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageBuilder;

import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ChatStompInterceptorTest {
    private static final String OFFERER = "offerer@example.com";
    private static final String OUTSIDER = "outsider@example.com";

    private ChatService chatService;
    private JdbcTemplate jdbc;
    private ChatStompInterceptor guard;
    private ChannelInterceptor inbound;
    private ChannelInterceptor outbound;

    @BeforeEach
    void setUp() {
        chatService = mock(ChatService.class);
        jdbc = mock(JdbcTemplate.class);
        guard = new ChatStompInterceptor(chatService, jdbc);
        inbound = guard.inboundInterceptor();
        outbound = guard.outboundInterceptor();
        // Token "jti-1" of an enabled account with version 0 is active
        active(OFFERER, "jti-1", true);
        active(OUTSIDER, "jti-1", true);
        when(chatService.isParticipant(OFFERER, 99L)).thenReturn(true);
    }

    /** What the database answers for "is this token of this account still usable". */
    private void active(String email, String jti, boolean value) {
        when(jdbc.queryForObject(anyString(), eq(Boolean.class), eq(email), eq(0), eq(jti))).thenReturn(value);
    }

    private static Map<String, Object> handshake(String email, String jti) {
        Map<String, Object> attributes = new HashMap<>();
        attributes.put(ChatHandshakeInterceptor.JTI_ATTRIBUTE, jti);
        attributes.put(ChatHandshakeInterceptor.EXPIRES_AT_ATTRIBUTE, Instant.now().plusSeconds(3600));
        attributes.put(ChatHandshakeInterceptor.EMAIL_ATTRIBUTE, email);
        attributes.put(ChatHandshakeInterceptor.TOKEN_VERSION_ATTRIBUTE, 0);
        return attributes;
    }

    private static Message<byte[]> stomp(StompCommand command, String sessionId, Map<String, Object> attributes,
                                         String user, String destination) {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(command);
        accessor.setSessionId(sessionId);
        accessor.setSessionAttributes(attributes);
        if (user != null) {
            accessor.setUser(() -> user);
        }
        if (destination != null) {
            accessor.setDestination(destination);
        }
        accessor.setLeaveMutable(true);
        return MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
    }

    private static Message<byte[]> offerer(StompCommand command, String destination) {
        return stomp(command, "s1", handshake(OFFERER, "jti-1"), OFFERER, destination);
    }

    private static Message<byte[]> brokerMessage(String sessionId, String destination) {
        SimpMessageHeaderAccessor accessor = SimpMessageHeaderAccessor.create(SimpMessageType.MESSAGE);
        accessor.setSessionId(sessionId);
        accessor.setDestination(destination);
        accessor.setLeaveMutable(true);
        return MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
    }

    private void assertRefused(Message<byte[]> message, String description) {
        assertThrows(MessageDeliveryException.class, () -> inbound.preSend(message, null), description);
    }

    private void assertAccepted(Message<byte[]> message) {
        assertSame(message, inbound.preSend(message, null));
    }

    @Test
    void subscribeByParticipantIsAllowed() {
        assertAccepted(offerer(StompCommand.SUBSCRIBE, "/topic/chat/99"));
    }

    @Test
    void subscribeToTheOwnErrorQueueIsAllowed() {
        assertAccepted(offerer(StompCommand.SUBSCRIBE, "/user/queue/errors"));
    }

    @Test
    void subscribeByNonParticipantIsRejected() {
        assertRefused(stomp(StompCommand.SUBSCRIBE, "s2", handshake(OUTSIDER, "jti-1"), OUTSIDER, "/topic/chat/99"),
                "outsider");
    }

    @Test
    void everyOtherSubscriptionIncludingAntPatternsIsRejectedWithoutAnyLookup() {
        List<String> destinations = List.of(
                "/topic/**", "/topic/*", "/topic/*/99", "/topic/ch*/99", "/topic/?hat/99", "/**", "/topic",
                "/topic/{name}/99", "/queue/**", "/queue/errors-user-s2", "/user/**", "/user/queue/*",
                "/user/offerer@example.com/queue/errors", "/app/chat/99",
                "/topic/chat", "/topic/chat/", "/topic/chat/0", "/topic/chat/007", "/topic/chat/12x",
                "/topic/chat/*", "/topic/chat/**", "/topic/chat/99/extra", "/topic/chat/99/**",
                "/topic/chat/1234567890123456789");
        for (String destination : destinations) {
            assertRefused(offerer(StompCommand.SUBSCRIBE, destination), destination);
        }
        assertRefused(offerer(StompCommand.SUBSCRIBE, null), "no destination");
        verify(chatService, never()).isParticipant(anyString(), anyLong());
    }

    @Test
    void sendIsAllowedOnlyToTheChatHandler() {
        assertAccepted(offerer(StompCommand.SEND, "/app/chat/99"));
        for (String destination : List.of("/topic/chat/99", "/topic/**", "/queue/errors-user-s2",
                "/user/offerer@example.com/queue/errors", "/app/chat/", "/app/chat/99/x", "/app/chat/**", "/app/other")) {
            assertRefused(offerer(StompCommand.SEND, destination), destination);
        }
    }

    @Test
    void clientFramesOutsideTheAllowlistAreRejected() {
        for (StompCommand command : List.of(StompCommand.MESSAGE, StompCommand.ACK, StompCommand.NACK,
                StompCommand.BEGIN, StompCommand.COMMIT, StompCommand.ABORT, StompCommand.CONNECTED,
                StompCommand.RECEIPT, StompCommand.ERROR)) {
            assertRefused(offerer(command, "/topic/chat/99"), command + " to the broker");
            assertRefused(offerer(command, "/app/chat/99"), command + " to the handler");
        }
    }

    @Test
    void connectUnsubscribeDisconnectAndHeartbeatsPass() {
        assertAccepted(offerer(StompCommand.CONNECT, null));
        assertAccepted(offerer(StompCommand.STOMP, null));
        assertAccepted(offerer(StompCommand.UNSUBSCRIBE, null));
        assertAccepted(offerer(StompCommand.DISCONNECT, null));

        StompHeaderAccessor heartbeat = StompHeaderAccessor.createForHeartbeat();
        heartbeat.setSessionId("s1");
        assertAccepted(MessageBuilder.createMessage(new byte[0], heartbeat.getMessageHeaders()));
        // The server creates this one itself when a socket closes; it must reach the broker.
        SimpMessageHeaderAccessor closed = SimpMessageHeaderAccessor.create(SimpMessageType.DISCONNECT);
        closed.setSessionId("s1");
        assertAccepted(MessageBuilder.createMessage(new byte[0], closed.getMessageHeaders()));
        // A command-less broker message from a client side channel is not accepted.
        assertRefused(brokerMessage("s1", "/topic/chat/99"), "command-less MESSAGE");
    }

    @Test
    void inactiveTokenOrAccountCannotConnectSubscribeSendOrUnsubscribe() {
        // The query covers revocation, the enabled flag and the token version.
        active(OFFERER, "jti-1", false);
        for (StompCommand command : List.of(StompCommand.CONNECT, StompCommand.SUBSCRIBE, StompCommand.SEND,
                StompCommand.UNSUBSCRIBE)) {
            assertRefused(offerer(command, command == StompCommand.SEND ? "/app/chat/99" : "/topic/chat/99"),
                    command.name());
        }
    }

    @Test
    void expiredHandshakeTokenIsRejected() {
        Map<String, Object> attributes = handshake(OFFERER, "jti-1");
        attributes.put(ChatHandshakeInterceptor.EXPIRES_AT_ATTRIBUTE, Instant.now().minusSeconds(1));

        assertRefused(stomp(StompCommand.SEND, "s4", attributes, OFFERER, "/app/chat/99"), "expired");
    }

    @Test
    void sessionWithoutHandshakeTokenOrWithAnotherPrincipalIsRejected() {
        assertRefused(stomp(StompCommand.SEND, "s5", new HashMap<>(), OFFERER, "/app/chat/99"), "no token");
        assertRefused(stomp(StompCommand.SEND, "s5", handshake(OFFERER, "jti-1"), null, "/app/chat/99"), "no user");
        assertRefused(stomp(StompCommand.SEND, "s5", handshake(OFFERER, "jti-1"), OUTSIDER, "/app/chat/99"), "mismatch");
    }

    @Test
    void outboundDeliversOnlyOwnChatsAndOwnErrorQueue() {
        inbound.preSend(offerer(StompCommand.CONNECT, null), null);

        Message<byte[]> chat = brokerMessage("s1", "/topic/chat/99");
        assertSame(chat, outbound.preSend(chat, null));
        Message<byte[]> error = brokerMessage("s1", "/queue/errors-users1");
        assertSame(error, outbound.preSend(error, null));

        assertNull(outbound.preSend(brokerMessage("s1", "/topic/chat/100"), null), "not a participant");
        assertNull(outbound.preSend(brokerMessage("s1", "/queue/errors-users2"), null), "another session's queue");
        assertNull(outbound.preSend(brokerMessage("s1", "/topic/other"), null), "unlisted destination");
        assertNull(outbound.preSend(brokerMessage("unknown", "/topic/chat/99"), null), "unknown session");
    }

    @Test
    void outboundMessagesStopOnceTheTokenOrAccountIsNoLongerActive() {
        inbound.preSend(offerer(StompCommand.CONNECT, null), null);

        active(OFFERER, "jti-1", false);

        assertNull(outbound.preSend(brokerMessage("s1", "/topic/chat/99"), null));
        assertNull(outbound.preSend(brokerMessage("s1", "/queue/errors-users1"), null));
    }

    @Test
    void disconnectedSessionsAreForgotten() {
        inbound.preSend(offerer(StompCommand.CONNECT, null), null);
        inbound.preSend(offerer(StompCommand.DISCONNECT, null), null);

        assertNull(outbound.preSend(brokerMessage("s1", "/topic/chat/99"), null));
    }
}
