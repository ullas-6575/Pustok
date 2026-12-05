package com.example.EPustok.market;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.EPustok.chat.ChatService;
import com.example.EPustok.support.WebIT;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Renders the real resell template: offer actions, names, chat access and only the buttons that work. */
class ResellPageIT extends WebIT {

    @Autowired ChatService chat;

    private long offer(Person offerer, long listing) throws Exception {
        mvc.perform(form(offerer, "/resell/{id}/offers", listing)
                .param("offeredTitle", "Offered").param("offeredAuthor", "Someone"));
        return jdbc.queryForObject("SELECT id FROM marketplace_exchange_offers WHERE listing_id=? AND offerer_id=?",
                Long.class, listing, offerer.id());
    }

    private String chatUrl(Person who, long offer) throws Exception {
        String url = mvc.perform(form(who, "/exchange-offers/{id}/chat", offer)).andReturn().getResponse().getRedirectedUrl();
        assertTrue(url.startsWith("/chat/"), url);
        return url;
    }

    @Test void proposedOffersShowTheirActionsNamesAndChatAndKeepTheChatAfterAcceptance() throws Exception {
        Person owner = seller();
        Person offerer = buyer();
        long listing = exchange(owner, unique("swap"));
        long offer = offer(offerer, listing);

        String received = page(owner, "/resell");
        assertTrue(received.contains("/exchange-offers/" + offer + "/accept"));
        assertTrue(received.contains("/exchange-offers/" + offer + "/reject"));
        assertTrue(received.contains("/exchange-offers/" + offer + "/chat"));
        assertTrue(received.contains("Offered by " + offerer.name()));
        assertFalse(received.contains("/withdraw"));

        String sent = page(offerer, "/resell");
        assertTrue(sent.contains("/exchange-offers/" + offer + "/withdraw"));
        assertTrue(sent.contains("/exchange-offers/" + offer + "/chat"));
        assertTrue(sent.contains("Listed by " + owner.name()));
        assertFalse(sent.contains("/accept"));

        mvc.perform(form(owner, "/exchange-offers/{id}/accept", offer));
        assertEquals("CLOSED", text("SELECT status FROM marketplace_resell_listings WHERE id=?", listing));

        String url = chatUrl(owner, offer);
        assertEquals(url, chatUrl(offerer, offer));
        long conversation = Long.parseLong(url.substring("/chat/".length()));
        chat.sendMessage(owner.email(), conversation, "When shall we meet?");
        chat.sendMessage(offerer.email(), conversation, "Tomorrow.");
        // Times are shown in the application's zone (Asia/Dhaka unless configured), with its offset.
        assertTrue(page(owner, url).matches("(?s).*class=\"msg-time\">\\d{2}:\\d{2} UTC\\+06:00<.*"));
        page(offerer, url);

        String after = page(owner, "/resell");
        assertFalse(after.contains("/accept"));
        assertFalse(after.contains("/resell/" + listing + "/delete"), "a closed listing cannot be deleted");
        assertFalse(after.contains("/resell/" + listing + "/close"));
        assertTrue(after.contains("/exchange-offers/" + offer + "/chat"));
    }

    /** Normal users see exchange fields by default; resell fields are available only to approved merchants. */
    @Test void normalUserListingFormStartsAsExchange() throws Exception {
        String html = page(buyer(), "/resell");
        assertTrue(html.contains("id=\"desiredBookField\""));
        assertTrue(html.contains("id=\"priceField\" hidden"));
        assertFalse(html.contains("value=\"RESELL\""));
        assertTrue(html.contains("src=\"/js/resell.js\""));
        String script = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/js/resell.js"))
                .andReturn().getResponse().getContentAsString();
        assertTrue(script.contains("getElementById('desiredBookField').hidden = !exchange"));
        String css = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/css/base.css"))
                .andReturn().getResponse().getContentAsString();
        assertTrue(css.contains("[hidden] { display: none !important; }"));
    }

    @Test void strangersCannotOpenAnOffersChat() throws Exception {
        Person owner = seller();
        long offer = offer(buyer(), exchange(owner, unique("swap")));

        String url = mvc.perform(form(buyer(), "/exchange-offers/{id}/chat", offer))
                .andReturn().getResponse().getRedirectedUrl();
        assertEquals("/resell", url);
    }

    @Test void deleteIsNotOfferedForAnOrderedListingEvenAfterItReopens() throws Exception {
        Person owner = seller();
        long ordered = resell(owner, unique("ordered"), "10.00");
        long free = resell(owner, unique("free"), "10.00");
        UUID order = UUID.randomUUID();
        jdbc.update("INSERT INTO purchase_order(id,buyer_id,recipient_name,phone,address,total,request_id,status) VALUES (?,?,'R','0','D',10,?,'CANCELLED')",
                order, buyer().id(), UUID.randomUUID());
        jdbc.update("INSERT INTO order_item(order_id,listing_id,seller_id,title,unit_price,quantity) VALUES (?,?,?,'t',10,1)",
                order, ordered, owner.id());

        String html = page(owner, "/resell");

        assertTrue(html.contains("/resell/" + free + "/delete"));
        assertFalse(html.contains("/resell/" + ordered + "/delete"));
        assertTrue(html.contains("/resell/" + ordered + "/close"));
    }

    @Test void adminCanCloseAndDeleteOtherUsersListingsFromTheCatalog() throws Exception {
        Person owner = seller();
        String title = unique("moderate");
        long first = resell(owner, title + " one", "10.00");
        long second = resell(owner, title + " two", "10.00");
        Person admin = admin();
        String url = "/catalog?type=resell&q=" + title;

        String html = page(admin, url);
        assertTrue(html.contains("/resell/" + first + "/close"));
        assertTrue(html.contains("/resell/" + second + "/delete"));
        assertFalse(page(buyer(), url).contains("/resell/" + first + "/close"));

        assertEquals("/catalog", mvc.perform(form(admin, "/resell/{id}/close", first).param("redirectTo", "/catalog"))
                .andReturn().getResponse().getRedirectedUrl());
        mvc.perform(form(admin, "/resell/{id}/delete", second));
        assertEquals("CLOSED", text("SELECT status FROM marketplace_resell_listings WHERE id=?", first));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM marketplace_resell_listings WHERE id=?", Integer.class, second));
    }
}
