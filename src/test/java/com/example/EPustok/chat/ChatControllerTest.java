package com.example.EPustok.chat;

import com.example.EPustok.market.ResellListings;
import java.security.Principal;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ChatControllerTest {
    private final ChatService service = mock(ChatService.class);
    private final SimpMessagingTemplate template = mock(SimpMessagingTemplate.class);
    private final ChatController controller = new ChatController(service, mock(ResellListings.class), template, mock(ChatImageService.class));
    private final Principal sender = () -> "offerer@example.com";

    @Test
    void rejectedMessageReportsTheReasonAndReturnsTheText() {
        when(service.sendMessage("offerer@example.com", 9L, "hello"))
                .thenThrow(new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Slow down."));

        ChatSendException failure = assertThrows(ChatSendException.class,
                () -> controller.handleMessage(9L, new ChatController.ChatPayload("hello"), sender));

        assertEquals(new ChatController.ChatError("Slow down.", "hello"), controller.sendRejected(failure));
        verifyNoInteractions(template);
    }

    @Test
    void unexpectedFailureHidesInternalDetail() {
        when(service.sendMessage("offerer@example.com", 9L, "hello"))
                .thenThrow(new IllegalStateException("table exchange_chat_message is broken"));

        ChatSendException failure = assertThrows(ChatSendException.class,
                () -> controller.handleMessage(9L, new ChatController.ChatPayload("hello"), sender));

        assertEquals(new ChatController.ChatError(ChatController.SEND_FAILED, "hello"), controller.sendRejected(failure));
        assertEquals(new ChatController.ChatError(ChatController.SEND_FAILED, null),
                controller.sendFailed(new IllegalStateException("internal")));
    }
}
