package com.example.EPustok.chat;

/** A chat message that was not accepted. Keeps the text so that the sender can get it back. */
class ChatSendException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    private final String content;

    ChatSendException(String reason, String content, Throwable cause) {
        super(reason, cause);
        this.content = content;
    }

    String getContent() {
        return content;
    }
}
