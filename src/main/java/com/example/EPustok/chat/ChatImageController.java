package com.example.EPustok.chat;

import java.io.IOException;
import java.time.Duration;
import java.util.Map;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartException;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.multipart.support.MissingServletRequestPartException;
import org.springframework.web.server.ResponseStatusException;

/**
 * Sharing photos in an exchange chat. The upload is a multipart POST that needs the CSRF token like every form; the
 * saved message is broadcast on the conversation topic, so the other reader sees it live. Access rules are in
 * {@link ChatImageService}. Anonymous requests never reach these methods (SecurityConfig: anyRequest().authenticated()).
 */
@Controller
public class ChatImageController {
    private static final String NOT_A_PHOTO = "Choose an image to send.";
    private static final String UPLOAD_UNREADABLE = "The upload could not be read. Try again.";

    private final ChatImageService images;
    private final SimpMessagingTemplate messagingTemplate;

    public ChatImageController(ChatImageService images, SimpMessagingTemplate messagingTemplate) {
        this.images = images;
        this.messagingTemplate = messagingTemplate;
    }

    @PostMapping(value = "/chat/{conversationId}/images", consumes = MediaType.MULTIPART_FORM_DATA_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    @ResponseBody
    public ResponseEntity<ChatService.ChatMessageView> upload(
            Authentication authentication,
            @PathVariable long conversationId,
            @RequestParam("file") MultipartFile file,
            @RequestParam(name = "caption", required = false) String caption) throws IOException {
        ChatService.ChatMessageView saved = images.send(authentication.getName(), conversationId, file.getBytes(), caption);
        messagingTemplate.convertAndSend("/topic/chat/" + conversationId, saved);
        return ResponseEntity.status(HttpStatus.CREATED).body(saved);
    }

    /**
     * The photo itself. The browser shows it inline; nothing sniffs the type, and it is cached only by the viewer's own
     * browser.
     */
    @GetMapping("/chat/{conversationId}/images/{imageId}")
    public ResponseEntity<byte[]> image(
            Authentication authentication,
            @PathVariable long conversationId,
            @PathVariable long imageId) {
        ChatImageService.StoredImage stored = images.image(authentication.getName(), conversationId, imageId);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(stored.contentType()))
                .cacheControl(CacheControl.maxAge(Duration.ofHours(1)).cachePrivate())
                .header(HttpHeaders.CONTENT_DISPOSITION, "inline")
                .header("X-Content-Type-Options", "nosniff")
                .body(stored.bytes());
    }

    /** Refusals as JSON, so the page can show the reason next to the photo. Messages are fixed or come from the service. */
    @ExceptionHandler(ResponseStatusException.class)
    ResponseEntity<Map<String, String>> refused(ResponseStatusException e) {
        String message = e.getReason() != null ? e.getReason() : "The photo could not be shared.";
        return ResponseEntity.status(e.getStatusCode()).contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("message", message));
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    ResponseEntity<Map<String, String>> tooLarge(MaxUploadSizeExceededException e) {
        return ResponseEntity.status(HttpStatus.CONTENT_TOO_LARGE).contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("message", "Images must be " + describe(images.maxBytes()) + " or smaller."));
    }

    @ExceptionHandler({MissingServletRequestParameterException.class, MissingServletRequestPartException.class})
    ResponseEntity<Map<String, String>> noFile(Exception e) {
        return ResponseEntity.badRequest().contentType(MediaType.APPLICATION_JSON).body(Map.of("message", NOT_A_PHOTO));
    }

    @ExceptionHandler(MultipartException.class)
    ResponseEntity<Map<String, String>> unreadable(MultipartException e) {
        return ResponseEntity.badRequest().contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("message", UPLOAD_UNREADABLE));
    }

    private static String describe(long bytes) {
        return bytes % 1_048_576 == 0 ? (bytes / 1_048_576) + " MB" : bytes + " bytes";
    }
}
