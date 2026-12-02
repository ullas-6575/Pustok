package com.example.EPustok.market;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/** Owner accepts or rejects an exchange offer; the offerer withdraws their own. Rules live in MarketService. */
@Controller
@RequestMapping("/exchange-offers")
public class ExchangeOfferController {
    private static final Logger log = LoggerFactory.getLogger(ExchangeOfferController.class);

    private final MarketService market;
    private final ExchangeChats chats;

    public ExchangeOfferController(MarketService market, ExchangeChats chats) {
        this.market = market;
        this.chats = chats;
    }

    /** Opens, or creates, the chat between the listing owner and the offerer. Works after the listing has closed. */
    @PostMapping("/{offerId}/chat")
    public String chat(Authentication authentication, @PathVariable long offerId, RedirectAttributes flash) {
        try {
            return "redirect:/chat/" + openChat(authentication.getName(), offerId);
        } catch (ResponseStatusException e) {
            return failed(flash, e);
        }
    }

    @PostMapping("/{offerId}/accept")
    public String accept(Authentication authentication, @PathVariable long offerId, RedirectAttributes flash) {
        try {
            market.acceptExchangeOffer(authentication.getName(), offerId);
            // The listing is now closed; make sure the two users still have a conversation.
            try {
                openChat(authentication.getName(), offerId);
            } catch (RuntimeException e) {
                log.warn("Could not open the chat for accepted offer {}", offerId, e);
            }
            flash.addFlashAttribute("message", "Offer accepted. The other offers on this listing were declined.");
        } catch (ResponseStatusException e) {
            return failed(flash, e);
        }
        return "redirect:/resell";
    }

    @PostMapping("/{offerId}/reject")
    public String reject(Authentication authentication, @PathVariable long offerId, RedirectAttributes flash) {
        try {
            market.rejectExchangeOffer(authentication.getName(), offerId);
            flash.addFlashAttribute("message", "Offer declined.");
        } catch (ResponseStatusException e) {
            return failed(flash, e);
        }
        return "redirect:/resell";
    }

    @PostMapping("/{offerId}/withdraw")
    public String withdraw(Authentication authentication, @PathVariable long offerId, RedirectAttributes flash) {
        try {
            market.withdrawExchangeOffer(authentication.getName(), offerId);
            flash.addFlashAttribute("message", "Your offer has been withdrawn.");
        } catch (ResponseStatusException e) {
            return failed(flash, e);
        }
        return "redirect:/resell";
    }

    /** offerChat checks that the caller is one of the two parties before the chat is opened for the offerer. */
    private long openChat(String email, long offerId) {
        MarketService.OfferChat target = market.offerChat(email, offerId);
        return chats.openOrGet(target.offererEmail(), target.listingId());
    }

    /** Failures are flashed as both message and error so the resell page shows them as an alert. */
    private static String failed(RedirectAttributes flash, ResponseStatusException e) {
        String reason = e.getReason() != null ? e.getReason() : "The request could not be completed.";
        flash.addFlashAttribute("message", reason);
        flash.addFlashAttribute("error", reason);
        return "redirect:/resell";
    }
}
