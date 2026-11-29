package com.example.EPustok.chat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.EPustok.chat.ChatSecurityIT.Client;
import com.example.EPustok.identity.JwtService;
import com.example.EPustok.identity.User;
import com.example.EPustok.identity.UserRepository;
import com.example.EPustok.support.PostgresIT;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.messaging.simp.SimpMessagingTemplate;

/**
 * Photos in exchange chats against the running server: real HTTP with CSRF, the STOMP topic, and PostgreSQL. The
 * photo limit per conversation is set to 3 an hour for this context.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"JWT_SECRET=NcGBobrtXXMal+63hf+B9s0jaGbJ4JTyeT1+ZKP4mwc=", "chat.image.max-per-hour=3"})
class ChatImageIT extends PostgresIT {
    private static final Duration TIMEOUT = Duration.ofSeconds(10);
    private static final String BOUNDARY = "pustok-photo-boundary";
    private static final Pattern IMAGE_URL = Pattern.compile("\"imageUrl\":\"([^\"]+)\"");
    private static final Pattern CSRF_FIELD = Pattern.compile("name=\"_csrf\"[^>]*value=\"([^\"]+)\"");

    @Value("${local.server.port}") int port;
    @Autowired UserRepository users;
    @Autowired JdbcTemplate jdbc;
    @Autowired JwtService tokens;
    @Autowired SimpMessagingTemplate broker;

    private final HttpClient http = HttpClient.newHttpClient();
    private final List<Client> clients = new ArrayList<>();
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
                        + "values (?, 'EXCHANGE', 'Torn copy', 'Author', 'GOOD') returning id",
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
    void aPhotoSentByOneReaderIsDeliveredLiveAndKeptInTheHistory() throws Exception {
        Client ownerSocket = subscribed(owner);
        Client offererSocket = subscribed(offerer);
        byte[] photo = png(30, 20);

        HttpResponse<String> sent = upload(offerer, conversationId, photo, "Cover is torn");

        assertEquals(201, sent.statusCode(), sent.body());
        String imageUrl = first(IMAGE_URL, sent.body());
        assertEquals("/chat/" + conversationId + "/images/", imageUrl.substring(0, imageUrl.lastIndexOf('/') + 1));
        assertTrue(sent.body().contains("\"content\":\"Cover is torn\""));
        // The other reader sees it on the topic; so does the sender, whose page deduplicates by id.
        assertNotNull(ownerSocket.await(frame -> frame.startsWith("MESSAGE") && frame.contains(imageUrl)));
        assertNotNull(offererSocket.await(frame -> frame.startsWith("MESSAGE") && frame.contains(imageUrl)));

        String history = get("/chat/" + conversationId + "/messages", owner).body();
        assertTrue(history.contains(imageUrl) && history.contains("Cover is torn"), history);

        HttpResponse<byte[]> image = getBytes(imageUrl, owner);
        assertEquals(200, image.statusCode());
        assertEquals("image/png", image.headers().firstValue("Content-Type").orElse(""));
        assertEquals("inline", image.headers().firstValue("Content-Disposition").orElse(""));
        assertEquals("nosniff", image.headers().firstValue("X-Content-Type-Options").orElse(""));
        assertTrue(image.headers().firstValue("Cache-Control").orElse("").contains("private"));
        assertTrue(image.body().length > 8 && (image.body()[1] == 'P' && image.body()[2] == 'N' && image.body()[3] == 'G'));
        assertEquals(1, jdbc.queryForObject("select count(*) from exchange_chat_image where conversation_id = ?",
                Integer.class, conversationId));
        assertEquals(1, jdbc.queryForObject("select count(*) from exchange_chat_message where conversation_id = ? "
                + "and image_id is not null and content = 'Cover is torn'", Integer.class, conversationId));
    }

    @Test
    void aPhotoWithoutACaptionIsSentAndShownWithoutText() throws Exception {
        HttpResponse<String> sent = upload(owner, conversationId, png(8, 8), "");

        assertEquals(201, sent.statusCode(), sent.body());
        assertTrue(sent.body().contains("\"content\":\"\""));
        assertTrue(get("/chat/" + conversationId + "/messages", offerer).body().contains("\"imageUrl\""));
    }

    @Test
    void nonParticipantsGetTheSame404ForUploadsAndForImagesTheyDoNotOwn() throws Exception {
        HttpResponse<String> stored = upload(owner, conversationId, png(10, 10), "mine");
        String imageUrl = first(IMAGE_URL, stored.body());
        User third = account("Third");
        long otherListing = jdbc.queryForObject(
                "insert into marketplace_resell_listings(user_id, listing_type, title, author, book_condition) "
                        + "values (?, 'EXCHANGE', 'Other', 'Author', 'GOOD') returning id", Long.class, third.getId());
        long otherConversation = jdbc.queryForObject(
                "insert into exchange_conversation(listing_id, owner_id, offerer_id) values (?, ?, ?) returning id",
                Long.class, otherListing, third.getId(), owner.getId());

        HttpResponse<String> outsiderUpload = upload(outsider, conversationId, png(10, 10), "");
        HttpResponse<String> unknownConversation = upload(outsider, conversationId + 100_000, png(10, 10), "");
        assertEquals(404, outsiderUpload.statusCode());
        assertEquals(404, unknownConversation.statusCode());
        assertEquals(outsiderUpload.body(), unknownConversation.body(), "a stranger cannot tell the two apart");

        HttpResponse<byte[]> strangerView = getBytes(imageUrl, outsider);
        HttpResponse<byte[]> strangerMissing = getBytes("/chat/" + conversationId + "/images/999999999", outsider);
        HttpResponse<byte[]> missingImage = getBytes("/chat/" + conversationId + "/images/999999999", owner);
        HttpResponse<byte[]> wrongConversation = getBytes("/chat/" + otherConversation + "/images/"
                + imageUrl.substring(imageUrl.lastIndexOf('/') + 1), owner);
        assertEquals(404, strangerView.statusCode());
        assertEquals(404, strangerMissing.statusCode());
        assertEquals(404, missingImage.statusCode());
        assertEquals(404, wrongConversation.statusCode());
        // A stranger gets the same answer for a photo that exists and one that does not: the conversation check
        // comes first, so the photo's existence is never shown.
        assertEquals(new String(strangerMissing.body(), StandardCharsets.UTF_8),
                new String(strangerView.body(), StandardCharsets.UTF_8));
        assertEquals("{\"message\":\"Conversation not found\"}", new String(strangerView.body(), StandardCharsets.UTF_8));
        // A participant asking for a photo that is not in this conversation gets the same answer as a missing one.
        assertEquals(new String(missingImage.body(), StandardCharsets.UTF_8),
                new String(wrongConversation.body(), StandardCharsets.UTF_8));
        assertEquals("{\"message\":\"Image not found\"}", new String(missingImage.body(), StandardCharsets.UTF_8));
        assertEquals(1, jdbc.queryForObject("select count(*) from exchange_chat_image where conversation_id = ?",
                Integer.class, conversationId), "the stranger's upload stored nothing");
    }

    @Test
    void anonymousRequestsAreRefusedAndStoreNothing() throws Exception {
        HttpResponse<String> upload = post(null, conversationId, List.of(
                file(png(10, 10), "photo.png", "image/png"), field("caption", "no session")));
        assertNotEquals(201, upload.statusCode());
        assertEquals(0, storedImages());

        HttpResponse<byte[]> image = getBytes("/chat/" + conversationId + "/images/1", (User) null);
        assertEquals(302, image.statusCode());
        assertTrue(image.headers().firstValue("Location").orElse("").endsWith("/signin"));
    }

    @Test
    void uploadWithoutTheCsrfTokenIsRefused() throws Exception {
        String cookie = cookie(owner);
        HttpResponse<String> response = post(cookie, conversationId, List.of(
                file(png(10, 10), "photo.png", "image/png")));

        assertEquals(403, response.statusCode());
        assertEquals(0, storedImages());
    }

    @Test
    void wrongContentsAndEmptyFilesGetAReasonAndStoreNothing() throws Exception {
        // A PNG name and a PNG content type, but the bytes are a script: the magic bytes are checked, not the claim.
        byte[] fakePng = concat(new byte[] {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'},
                "<script>alert(1)</script>".getBytes(StandardCharsets.US_ASCII));
        HttpResponse<String> fake = upload(owner, conversationId, fakePng, "");
        assertEquals(415, fake.statusCode());
        assertTrue(fake.body().contains("could not be read"), fake.body());

        HttpResponse<String> bmp = upload(owner, conversationId, new byte[] {'B', 'M', 0, 0, 0, 0, 0, 0, 0, 0}, "");
        assertEquals(415, bmp.statusCode());
        assertTrue(bmp.body().contains("Only JPEG, PNG, WebP or GIF"), bmp.body());

        HttpResponse<String> empty = upload(owner, conversationId, new byte[0], "");
        assertEquals(400, empty.statusCode());
        assertTrue(empty.body().contains("Choose an image to send."), empty.body());

        assertEquals(0, storedImages());
    }

    @Test
    void aFileOverTheLimitIsRefusedBeforeItIsStored() throws Exception {
        byte[] tooBig = new byte[3 * 1024 * 1024 + 1];
        tooBig[0] = (byte) 0xFF;
        tooBig[1] = (byte) 0xD8;
        tooBig[2] = (byte) 0xFF;

        HttpResponse<String> response = upload(owner, conversationId, tooBig, "");

        assertEquals(413, response.statusCode());
        assertTrue(response.body().contains("Images must be 3 MB or smaller."), response.body());
        assertEquals(0, storedImages());
    }

    @Test
    void theHourlyLimitStopsTheFourthPhotoInAConversation() throws Exception {
        for (int i = 0; i < 3; i++) {
            assertEquals(201, upload(owner, conversationId, png(6, 6), "photo " + i).statusCode());
        }

        HttpResponse<String> refused = upload(owner, conversationId, png(6, 6), "one too many");

        assertEquals(429, refused.statusCode());
        assertTrue(refused.body().contains("too many photos"), refused.body());
        assertEquals(3, storedImages());
    }

    @Test
    void theChatPageOffersTheUploadControl() throws Exception {
        HttpResponse<String> page = get("/chat/" + conversationId, owner);

        assertEquals(200, page.statusCode());
        String body = page.body();
        assertTrue(body.contains("id=\"attachBtn\"") && body.contains(">Attach image</button>"), "attach button");
        assertTrue(body.contains("type=\"file\"") && body.contains("id=\"imageFile\""), "file input");
        assertTrue(body.contains("accept=\"image/jpeg,image/png,image/webp,image/gif\""), "accepted types");
        assertTrue(body.contains("action=\"/chat/" + conversationId + "/images\""), "upload action");
        assertTrue(body.contains("data-image-max-bytes=\"3145728\""), "size limit for the preview check");
        assertTrue(body.contains("name=\"caption\""), "caption field");
        assertTrue(body.contains("id=\"chatForm\""), "text chat still rendered");
        assertTrue(page.headers().firstValue("Content-Security-Policy").orElse("").contains("img-src 'self' data:"));
    }

    private User account(String name) {
        return users.saveAndFlush(new User(name, "photo-" + UUID.randomUUID() + "@example.com", "test-only"));
    }

    private int storedImages() {
        return jdbc.queryForObject("select count(*) from exchange_chat_image where conversation_id = ?",
                Integer.class, conversationId);
    }

    private String cookie(User user) {
        return tokens.cookieName() + "=" + tokens.issue(user.getEmail());
    }

    /**
     * Sends a photo the way the page does: the CSRF field from the chat page, then the file and the caption. The CSRF
     * token is taken from a page of the same session, which every signed-in page renders through the sign-out form.
     */
    private HttpResponse<String> upload(User as, long conversationId, byte[] photo, String caption) throws Exception {
        String cookie = cookie(as);
        String csrf = csrf(cookie);
        return post(cookie, conversationId, List.of(field("_csrf", csrf), file(photo, "photo.png", "image/png"),
                field("caption", caption)));
    }

    private String csrf(String cookie) throws Exception {
        HttpResponse<String> page = http.send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/chat")).header("Cookie", cookie).build(),
                HttpResponse.BodyHandlers.ofString());
        Matcher matcher = CSRF_FIELD.matcher(page.body());
        assertTrue(matcher.find(), "the page carries a CSRF field");
        return matcher.group(1);
    }

    private record Part(String name, String filename, String contentType, byte[] content) {}

    private static Part field(String name, String value) {
        return new Part(name, null, null, value.getBytes(StandardCharsets.UTF_8));
    }

    private static Part file(byte[] content, String filename, String contentType) {
        return new Part("file", filename, contentType, content);
    }

    private HttpResponse<String> post(String cookie, long conversationId, List<Part> parts) throws Exception {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        for (Part part : parts) {
            body.writeBytes(("--" + BOUNDARY + "\r\n").getBytes(StandardCharsets.US_ASCII));
            String disposition = "Content-Disposition: form-data; name=\"" + part.name() + "\""
                    + (part.filename() == null ? "" : "; filename=\"" + part.filename() + "\"");
            body.writeBytes((disposition + "\r\n").getBytes(StandardCharsets.US_ASCII));
            if (part.contentType() != null) {
                body.writeBytes(("Content-Type: " + part.contentType() + "\r\n").getBytes(StandardCharsets.US_ASCII));
            }
            body.writeBytes("\r\n".getBytes(StandardCharsets.US_ASCII));
            body.writeBytes(part.content());
            body.writeBytes("\r\n".getBytes(StandardCharsets.US_ASCII));
        }
        body.writeBytes(("--" + BOUNDARY + "--\r\n").getBytes(StandardCharsets.US_ASCII));
        HttpRequest.Builder request = HttpRequest.newBuilder(
                        URI.create("http://localhost:" + port + "/chat/" + conversationId + "/images"))
                .header("Content-Type", "multipart/form-data; boundary=" + BOUNDARY)
                .header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofByteArray(body.toByteArray()));
        if (cookie != null) {
            request.header("Cookie", cookie);
        }
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> get(String path, User as) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path));
        if (as != null) {
            request.header("Cookie", cookie(as));
        }
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<byte[]> getBytes(String path, User as) throws Exception {
        return getBytes(path, as == null ? null : cookie(as));
    }

    private HttpResponse<byte[]> getBytes(String path, String cookie) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(
                path.startsWith("http") ? path : "http://localhost:" + port + path));
        if (cookie != null) {
            request.header("Cookie", cookie);
        }
        return http.send(request.build(), HttpResponse.BodyHandlers.ofByteArray());
    }

    /** A photo of the given size as a PNG file. */
    private static byte[] png(int width, int height) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB), "png", out);
        return out.toByteArray();
    }

    private static String first(Pattern pattern, String text) {
        Matcher matcher = pattern.matcher(text);
        assertTrue(matcher.find(), "no match in " + text);
        return matcher.group(1);
    }

    private static byte[] concat(byte[] a, byte[] b) {
        byte[] out = new byte[a.length + b.length];
        System.arraycopy(a, 0, out, 0, a.length);
        System.arraycopy(b, 0, out, a.length, b.length);
        return out;
    }

    /** Connected to the broker and confirmed to be receiving this conversation's topic. */
    private Client subscribed(User user) throws Exception {
        Client client = new Client();
        client.socket = http.newWebSocketBuilder()
                .header("Cookie", cookie(user))
                .buildAsync(URI.create("ws://localhost:" + port + "/ws-chat"), client)
                .get(TIMEOUT.toSeconds(), java.util.concurrent.TimeUnit.SECONDS);
        clients.add(client);
        client.send("CONNECT", "accept-version:1.2\nheart-beat:0,0", "");
        assertNotNull(client.await(frame -> frame.startsWith("CONNECTED")));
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
}
