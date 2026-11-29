package com.example.EPustok.identity;

import java.util.Set;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/** HTML account administration. Rejected requests return to the account page with a flashed error. */
@Controller
public class RoleController {
    static final String INVALID_REQUEST = "That request was not valid. Use the controls on this page.";

    private final AdminService admin;
    public RoleController(AdminService admin) { this.admin=admin; }
    @GetMapping("/admin")
    public String admin(@RequestParam(defaultValue="0") int page, Model model, RedirectAttributes redirect) {
        if (page < 0) {
            redirect.addFlashAttribute("error", "Invalid page");
            return "redirect:/admin";
        }
        model.addAttribute("accounts", admin.accounts(page, AdminService.DEFAULT_SIZE));
        model.addAttribute("page", Math.min(page, AdminService.MAX_PAGE));
        return "admin";
    }
    @PostMapping("/admin/users/{id}/roles")
    public String roles(@PathVariable long id, @RequestParam Set<Role> roles, RedirectAttributes redirect) {
        try {
            admin.changeRoles(id, roles);
            redirect.addFlashAttribute("message", "Account roles updated.");
        } catch (ResponseStatusException e) {
            flashError(redirect, e);
        }
        return "redirect:/admin";
    }
    @PostMapping("/admin/users/{id}/signout")
    public String signOut(@PathVariable long id, RedirectAttributes redirect) {
        try {
            admin.signOutEverywhere(id);
            redirect.addFlashAttribute("message", "Account signed out on all devices.");
        } catch (ResponseStatusException e) {
            flashError(redirect, e);
        }
        return "redirect:/admin";
    }
    @PostMapping("/admin/users/{id}/enabled")
    public String enabled(@PathVariable long id, @RequestParam boolean enabled, RedirectAttributes redirect) {
        try {
            admin.setEnabled(id, enabled);
            redirect.addFlashAttribute("message", enabled ? "Account enabled." : "Account disabled.");
        } catch (ResponseStatusException e) {
            flashError(redirect, e);
        }
        return "redirect:/admin";
    }
    /** Unknown role names, non-numeric values and missing fields. Only the admin handlers above take parameters. */
    @ExceptionHandler({MethodArgumentTypeMismatchException.class, MissingServletRequestParameterException.class})
    public String invalidRequest(RedirectAttributes redirect) {
        redirect.addFlashAttribute("error", INVALID_REQUEST);
        return "redirect:/admin";
    }
    @GetMapping("/seller")
    public String seller(Model model) { return "redirect:/seller/books"; }
    @GetMapping("/buyer")
    public String buyer(Model model) { model.addAttribute("role","BUYER"); return "workspace"; }

    private static void flashError(RedirectAttributes redirect, ResponseStatusException e) {
        redirect.addFlashAttribute("error", e.getReason() != null ? e.getReason() : "The account could not be updated.");
    }
}
