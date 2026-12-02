package com.example.EPustok.chat;

import com.example.EPustok.identity.JwtService;
import com.example.EPustok.identity.User;
import com.example.EPustok.identity.UserRepository;
import com.example.EPustok.support.PostgresIT;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.messaging.simp.SimpMessagingTemplate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Chat authorization against the running server: real WebSocket, STOMP handler, simple broker and PostgreSQL.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "JWT_SECRET=NcGBobrtXXMal+63hf+B9s0jaGbJ4JTyeT1+ZKP4mwc=")
class ChatSecurityIT extends PostgresIT {
    private static final Duration TIMEOUT = Duration.ofSeconds(10);

    @Value("${local.server.port}") int port;
    @Autowired UserRepository users;
    @Autowired JdbcTemplate jdbc;
    @Autowired JwtService tokens;
    @Autowired SimpMessagingTemplate broker;

    private final HttpClient http = HttpClient.newHttpClient();
    private final List<Client> clients = new java.util.ArrayList<>();
    private User owner;
    private User offerer;
    private User outsider;
    private long conversationId;

    @BeforeEach
    void createConversation() {
        owner = account("Owner");
        offerer = account("Offerer");
        outsider = account("Outsider");
        long listingId = jdbc.queryForObject(
                "insert into marketplace_resell_listings(user_id, listing_type, title, author, book_condition) "
                        + "values (?, 'EXCHANGE', 'Swap book', 'Author', 'GOOD') returning id",
                Long.class, owner.getId());
        conversationId = jdbc.queryForObject(
                "insert into exchange_conversation(listing_id, owner_id, offerer_id) values (?, ?, ?) returning id",
                Long.class, listingId, owner.getId(), offerer.getId());
    }

    @AfterEach
    void closeSockets() {
        clients.forEach(client -> client.socket.abort());
    }

    @Test
    void participantsExchangeMessagesThroughTheBroker() throws Exception {
        Client first = subscribed(owner);
        Client second = subscribed(offerer);

        second.send("SEND", "destination:/app/chat/" + conversationId + "\ncontent-type:application/json",
                "{\"content\":\"Swap on Friday?\"}");

        assertNotNull(first.await(frame -> frame.startsWith("MESSAGE") && frame.contains("Swap on Friday?")));
        assertNotNull(second.await(frame -> frame.startsWith("MESSAGE") && frame.contains("Swap on Friday?")));
        assertEquals(1, storedMessages());
    }

    @Test
    void patternAndForeignSubscriptionsAreRefusedAndReceiveNothing() throws Exception {
        Client victim = subscribed(owner);
        String topic = "/topic/chat/" + conversationId;

        for (String destination : List.of("/topic/**", "/topic/*/" + conversationId, "/topic/chat*/*", "/**",
                "/queue/**", "/user/**", topic)) {
            Client attacker = connected(outsider);
            attacker.subscribe("spy", destination);
            assertNotNull(attacker.await(frame -> frame.startsWith("ERROR")), destination + " must be refused");

            broker.convertAndSend(topic, "private-" + destination.length());
            assertNotNull(victim.await(frame -> frame.contains("private-" + destination.length())));
            assertNull(attacker.poll(frame -> frame.startsWith("MESSAGE"), Duration.ofMillis(300)), destination);
        }
    }

    @Test
    void clientMessageFramesCannotForgeChatMessagesOrReachTheHandler() throws Exception {
        Client victim = subscribed(owner);

        for (User sender : List.of(outsider, offerer)) {
            for (String destination : List.of("/topic/chat/" + conversationId, "/app/chat/" + conversationId,
                    "/topic/**")) {
                Client forger = connected(sender);
                forger.send("MESSAGE", "destination:" + destination + "\ncontent-type:application/json",
                        "{\"content\":\"forged\"}");
                assertNotNull(forger.await(frame -> frame.startsWith("ERROR")), destination);
            }
            Client publisher = connected(sender);
            publisher.send("SEND", "destination:/topic/chat/" + conversationId, "forged");
            assertNotNull(publisher.await(frame -> frame.startsWith("ERROR")));
        }

        assertNull(victim.poll(frame -> frame.contains("forged"), Duration.ofSeconds(1)));
        assertEquals(0, storedMessages());
    }

    @Test
    void disablingAnAccountCutsOffItsOpenSocketAndEnablingDoesNotRestoreIt() throws Exception {
        Client staying = subscribed(owner);
        Client disabled = subscribed(offerer);

        jdbc.update("update identity_users set enabled = false where id = ?", offerer.getId());
        broker.convertAndSend("/topic/chat/" + conversationId, "after-disable");

        assertNotNull(staying.await(frame -> frame.contains("after-disable")));
        assertNull(disabled.poll(frame -> frame.contains("after-disable"), Duration.ofSeconds(1)));

        jdbc.update("update identity_users set enabled = true where id = ?", offerer.getId());
        broker.convertAndSend("/topic/chat/" + conversationId, "after-enable");
        assertNotNull(staying.await(frame -> frame.contains("after-enable")));
        assertNull(disabled.poll(frame -> frame.contains("after-enable"), Duration.ofSeconds(1)));

        disabled.send("SEND", "destination:/app/chat/" + conversationId + "\ncontent-type:application/json",
                "{\"content\":\"still here\"}");
        assertNotNull(disabled.await(frame -> frame.startsWith("ERROR")));
        assertEquals(0, storedMessages());
    }

    @Test
    void signingOutEverywhereCutsOffEveryOpenSocketAndOldTokensCannotReconnect() throws Exception {
        Client staying = subscribed(owner);
        String oldToken = tokens.issue(offerer.getEmail());
        Client first = subscribed(offerer);
        Client second = subscribed(offerer);

        var signOut = http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/auth/logout-all"))
                .header("Authorization", "Bearer " + tokens.issue(offerer.getEmail()))
                .POST(HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(200, signOut.statusCode());

        broker.convertAndSend("/topic/chat/" + conversationId, "after-signout");
        assertNotNull(staying.await(frame -> frame.contains("after-signout")));
        assertNull(first.poll(frame -> frame.contains("after-signout"), Duration.ofSeconds(1)));
        assertNull(second.poll(frame -> frame.contains("after-signout"), Duration.ofSeconds(1)));
        for (Client client : List.of(first, second)) {
            client.send("SEND", "destination:/app/chat/" + conversationId + "\ncontent-type:application/json",
                    "{\"content\":\"still here\"}");
            assertNotNull(client.await(frame -> frame.startsWith("ERROR")));
        }
        assertEquals(0, storedMessages());

        var reconnect = http.newWebSocketBuilder()
                .header("Cookie", tokens.cookieName() + "=" + oldToken)
                .buildAsync(URI.create("ws://localhost:" + port + "/ws-chat"), new Client());
        assertThrows(java.util.concurrent.ExecutionException.class,
                () -> reconnect.get(TIMEOUT.toSeconds(), TimeUnit.SECONDS));
        // A login made afterwards works.
        subscribed(offerer);
    }

    @Test
    void rejectedSendIsReportedWithItsTextToTheSenderOnly() throws Exception {
        Client sender = connected(offerer);
        Client other = connected(owner);
        sender.subscribe("sub-errors", "/user/queue/errors");
        other.subscribe("sub-errors", "/user/queue/errors");
        String tooLong = "x".repeat(1001);

        // Subscribing is asynchronous, so repeat the refused send until the error arrives.
        String error = null;
        for (int attempt = 0; attempt < 20 && error == null; attempt++) {
            sender.send("SEND", "destination:/app/chat/" + conversationId + "\ncontent-type:application/json",
                    "{\"content\":\"" + tooLong + "\"}");
            error = sender.poll(frame -> frame.startsWith("MESSAGE"), Duration.ofMillis(500));
        }

        assertNotNull(error);
        assertTrue(error.contains("subscription:sub-errors"));
        assertTrue(error.contains("Message must be between 1 and 1000 characters"));
        assertTrue(error.contains(tooLong));
        assertNull(other.poll(frame -> frame.startsWith("MESSAGE"), Duration.ofMillis(500)));

        sender.send("SEND", "destination:/app/chat/" + conversationId + "\ncontent-type:application/json", "not json");
        assertNotNull(sender.await(frame -> frame.contains(ChatController.SEND_FAILED)));
    }

    @Test
    void historyIsPagedAndTheChatPageRenders() throws Exception {
        int total = ChatService.HISTORY_PAGE_SIZE + 5;
        for (int i = 1; i <= total; i++) {
            jdbc.update("insert into exchange_chat_message(conversation_id, sender_id, content) values (?, ?, ?)",
                    conversationId, owner.getId(), "line-" + i);
        }

        String newest = get("/chat/" + conversationId + "/messages", owner).body();
        List<Long> ids = Pattern.compile("\"id\":(\\d+)").matcher(newest).results()
                .map(match -> Long.parseLong(match.group(1))).toList();
        assertEquals(ChatService.HISTORY_PAGE_SIZE, ids.size());
        assertEquals(ids.stream().sorted().toList(), ids);
        assertTrue(newest.contains("\"line-" + total + "\""));
        assertFalse(newest.contains("\"line-5\""));

        String earlier = get("/chat/" + conversationId + "/messages?before=" + ids.get(0), owner).body();
        assertTrue(earlier.contains("\"line-1\"") && earlier.contains("\"line-5\""));
        assertFalse(earlier.contains("\"line-6\""));
        assertEquals(403, get("/chat/" + conversationId + "/messages", outsider).statusCode());

        HttpResponse<String> page = get("/chat/" + conversationId, owner);
        assertEquals(200, page.statusCode());
        assertTrue(page.body().contains("Load earlier messages"));
        assertTrue(page.body().contains("src=\"/js/chat.js\""));
        assertTrue(page.headers().firstValue("Content-Security-Policy").orElse("").contains("default-src 'self'"));
        assertEquals(200, get("/js/chat.js", null).statusCode());
    }

    private User account(String name) {
        return users.saveAndFlush(new User(name, "chat-" + UUID.randomUUID() + "@example.com", "test-only"));
    }

    private int storedMessages() {
        return jdbc.queryForObject("select count(*) from exchange_chat_message where conversation_id = ?",
                Integer.class, conversationId);
    }

    private HttpResponse<String> get(String path, User as) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path));
        if (as != null) {
            request.header("Cookie", tokens.cookieName() + "=" + tokens.issue(as.getEmail()));
        }
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private Client connected(User user) throws Exception {
        Client client = new Client();
        client.socket = http.newWebSocketBuilder()
                .header("Cookie", tokens.cookieName() + "=" + tokens.issue(user.getEmail()))
                .buildAsync(URI.create("ws://localhost:" + port + "/ws-chat"), client)
                .get(TIMEOUT.toSeconds(), TimeUnit.SECONDS);
        clients.add(client);
        client.send("CONNECT", "accept-version:1.2\nheart-beat:0,0", "");
        assertNotNull(client.await(frame -> frame.startsWith("CONNECTED")));
        return client;
    }

    /** Connected and confirmed to be receiving the conversation topic. */
    private Client subscribed(User user) throws Exception {
        Client client = connected(user);
        String topic = "/topic/chat/" + conversationId;
        client.subscribe("sub-0", topic);
        String probe = "probe-" + UUID.randomUUID();
        for (int attempt = 0; attempt < 50; attempt++) {
            broker.convertAndSend(topic, probe);
            if (client.poll(frame -> frame.contains(probe), Duration.ofMillis(200)) != null) {
                return client;
            }
        }
        throw new AssertionError("Subscription never became active");
    }

    /** Minimal STOMP client that can send any frame, including ones a well-behaved library would not. */
    static final class Client implements WebSocket.Listener {
        private final BlockingQueue<String> frames = new LinkedBlockingQueue<>();
        private final StringBuilder buffer = new StringBuilder();
        WebSocket socket;

        void send(String command, String headers, String body) {
            socket.sendText(command + "\n" + headers + "\n\n" + body + "\0", true).join();
        }

        void subscribe(String id, String destination) {
            send("SUBSCRIBE", "id:" + id + "\ndestination:" + destination, "");
        }

        String await(Predicate<String> wanted) throws InterruptedException {
            return poll(wanted, TIMEOUT);
        }

        /** The first matching frame within the timeout, or null. Other frames are discarded. */
        String poll(Predicate<String> wanted, Duration timeout) throws InterruptedException {
            long deadline = System.nanoTime() + timeout.toNanos();
            while (true) {
                String frame = frames.poll(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
                if (frame == null || wanted.test(frame)) {
                    return frame;
                }
            }
        }

        @Override
        public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
            buffer.append(data);
            int end;
            while ((end = buffer.indexOf("\0")) >= 0) {
                frames.add(buffer.substring(0, end).stripLeading());
                buffer.delete(0, end + 1);
            }
            webSocket.request(1);
            return null;
        }
    }
}
