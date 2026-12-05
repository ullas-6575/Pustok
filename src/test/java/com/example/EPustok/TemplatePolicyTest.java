package com.example.EPustok;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * The Content-Security-Policy allows no inline script or style, so a browser would silently ignore one. These checks
 * read the source files and fail before that happens. They do not replace looking at the pages in a browser.
 */
class TemplatePolicyTest {

    private static final Path RESOURCES = Path.of("src/main/resources");
    private static final int FLAGS = Pattern.CASE_INSENSITIVE | Pattern.DOTALL;

    private static final Map<String, Pattern> FORBIDDEN_IN_TEMPLATES = Map.of(
            "inline script (use a file under /static/js)",
            Pattern.compile("<script(?![^>]*\\s(?:th:)?src\\s*=)[^>]*>", FLAGS),
            "script element with a body",
            Pattern.compile("<script[^>]*(?<!/)>(?!\\s*</script>)", FLAGS),
            "style element", Pattern.compile("<style[\\s>]", FLAGS),
            "style attribute", Pattern.compile("\\s(?:th:|data-th-)?style\\s*=", FLAGS),
            "event handler attribute (use data-confirm or a script file)",
            Pattern.compile("[\\s\"'](?:th:|data-th-)?on[a-z]+\\s*=\\s*[\"']", FLAGS),
            "style or event handler set through th:attr",
            Pattern.compile("th:attr(?:append|prepend)?\\s*=\\s*\"(?:[^\"]*,)?\\s*(?:style|on[a-z]+)\\s*=", FLAGS),
            "javascript: URL", Pattern.compile("javascript\\s*:", FLAGS),
            "inlined expression in a script", Pattern.compile("th:inline\\s*=\\s*\"(?:javascript|css)\"", FLAGS));

    /** Setting element.style from a script is allowed by the policy; writing markup or style text is not. */
    private static final Pattern FORBIDDEN_IN_SCRIPTS = Pattern.compile(
            "setAttribute\\(\\s*['\"](?:style|on[a-z]+)['\"]|\\.cssText|createElement\\(\\s*['\"](?:style|script)['\"]"
                    + "|\\beval\\s*\\(|new\\s+Function\\b|\\.innerHTML\\s*=\\s*['\"`]", FLAGS);

    private static List<Path> files(String folder, String suffix) throws IOException {
        try (Stream<Path> walk = Files.walk(RESOURCES.resolve(folder))) {
            List<Path> found = walk.filter(path -> path.toString().endsWith(suffix)).sorted().toList();
            assertFalse(found.isEmpty(), "nothing to check under " + folder);
            return found;
        }
    }

    private static List<String> violations(String name, String source) {
        List<String> found = new ArrayList<>();
        FORBIDDEN_IN_TEMPLATES.forEach((rule, pattern) -> {
            Matcher matcher = pattern.matcher(source);
            while (matcher.find()) {
                found.add(name + ": " + rule + " near \"" + matcher.group().strip() + "\"");
            }
        });
        return found;
    }

    @Test void templatesContainNoInlineScriptsStylesOrHandlers() throws IOException {
        List<String> found = new ArrayList<>();
        for (Path template : files("templates", ".html")) {
            found.addAll(violations(template.toString(), Files.readString(template)));
        }
        assertEquals(List.of(), found);
    }

    /** Guards against a rule that passes only because its pattern no longer matches anything. */
    @Test void theRulesRecogniseWhatTheyForbid() {
        for (String markup : List.of(
                "<script>go()</script>", "<script type=\"module\">go()</script>", "<style>a{}</style>",
                "<p style=\"color:red\">", "<p th:style=\"${x}\">", "<form onsubmit=\"return false\">",
                "<form th:onsubmit=\"${x}\">", "<button type=\"button\" onclick='go()'>",
                "<p th:attr=\"data-a=${a},style=${b}\">", "<a href=\"javascript:go()\">",
                "<script th:inline=\"javascript\" src=\"a.js\"></script>")) {
            assertFalse(violations("sample", markup).isEmpty(), markup);
        }
        assertEquals(List.of(), violations("sample",
                "<script th:src=\"@{/js/app.js}\"></script><form data-confirm=\"Sure?\" action=\"/x\">"
                        + "<p th:attr=\"role=${a}\">condition = ok</p></form>"));
    }

    @Test void staticScriptsWriteNoInlineCodeOrStyleText() throws IOException {
        for (Path script : files("static/js", ".js")) {
            assertFalse(FORBIDDEN_IN_SCRIPTS.matcher(Files.readString(script)).find(), script.toString());
        }
    }

    /** data-confirm and the double-submit guard only work where /js/app.js is loaded, which the site header does. */
    @Test void everyPageThatAsksForConfirmationLoadsTheSharedScript() throws IOException {
        assertTrue(Files.readString(RESOURCES.resolve("templates/fragments/nav.html"))
                .contains("<script th:src=\"@{/js/app.js}\"></script>"));
        for (Path template : files("templates", ".html")) {
            String source = Files.readString(template);
            if (source.contains("data-confirm")) {
                assertTrue(source.contains("fragments/nav :: site-header("), template.toString());
            }
        }
    }

    @Test void everyReferencedScriptStylesheetAndIconExists() throws IOException {
        Pattern reference = Pattern.compile("[\"'{](/(?:css|js|images)/[A-Za-z0-9._-]+)");
        for (Path template : files("templates", ".html")) {
            String source = Files.readString(template);
            Matcher matcher = reference.matcher(source);
            while (matcher.find()) {
                assertTrue(Files.exists(RESOURCES.resolve("static" + matcher.group(1))),
                        template + " refers to " + matcher.group(1));
            }
            if (source.contains("<head>")) {
                assertTrue(source.contains("th:href=\"@{/images/favicon.svg}\""), template + " has no icon");
            }
        }
    }
}
