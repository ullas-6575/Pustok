package com.example.EPustok;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

/**
 * The chat page hides "Load earlier messages" with the hidden attribute. Button styles set display, which beats the
 * browser's own rule for hidden, so the shared stylesheet has to win. Checked on the source files; no browser here.
 */
class HiddenAttributeTest {

    private static String read(String file) throws IOException {
        return Files.readString(Path.of("src/main/resources", file));
    }

    @Test void hiddenElementsStayHiddenEvenWhenAStyleSetsDisplay() throws IOException {
        assertTrue(read("static/css/base.css").contains("[hidden] { display: none !important; }"));
    }

    @Test void theChatPageLoadsThatRuleAndHidesTheButtonThroughTheAttribute() throws IOException {
        String page = read("templates/chat.html");
        assertTrue(page.contains("/css/base.css"));
        assertTrue(page.contains("class=\"btn btn-secondary btn-sm load-earlier\" id=\"loadEarlier\""));
        assertTrue(read("static/js/chat.js").contains("earlierBtn.hidden = true"));
    }
}
