package com.example.EPustok.identity;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

@Controller
public class AuthController {
    static final String LOGIN_THROTTLED = "Too many sign-in attempts. Wait 15 minutes and try again.";
    static final String SIGNUP_THROTTLED = "Too many sign-up attempts. Wait 15 minutes and try again.";

    private final RegistrationService registration;
    private final AuthenticationManager authenticationManager;
    private final JwtService tokens;
    private final AuthRateLimiter limiter;

    public AuthController(RegistrationService registration, AuthenticationManager authenticationManager, JwtService tokens, AuthRateLimiter limiter) {
        this.registration = registration; this.authenticationManager = authenticationManager; this.tokens = tokens; this.limiter = limiter;
    }

    @GetMapping("/signup")
    public String signupPage(Model model) { model.addAttribute("form", new SignupForm()); return "auth/signup"; }

    @PostMapping("/signup")
    public String signup(@Valid @ModelAttribute("form") SignupForm form, BindingResult errors, HttpServletRequest request,
                         HttpServletResponse response, RedirectAttributes redirect) {
        if (errors.hasErrors()) return "auth/signup";
        String ip = AuthRateLimiter.clientIp(request);
        var slot = limiter.trySignup(ip);
        if (slot.isEmpty()) {
            response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
            errors.reject("throttled", SIGNUP_THROTTLED);
            return "auth/signup";
        }
        try {
            // A created account keeps its slot, so successful sign-ups are limited too.
            registration.register(form.getName(), form.getEmail(), form.getPassword());
        } catch (RegistrationService.DuplicateEmailException ex) {
            // Also keeps its slot: this response reveals that an email is registered.
            errors.rejectValue("email", "duplicate", ex.getMessage());
            return "auth/signup";
        } catch (RegistrationService.InvalidPasswordException ex) {
            limiter.release(slot.get());
            errors.rejectValue("password", "bytes", ex.getMessage());
            return "auth/signup";
        } catch (RuntimeException ex) {
            limiter.release(slot.get());
            throw ex;
        }
        redirect.addFlashAttribute("message", "Account created. Please sign in.");
        return "redirect:/signin";
    }

    @GetMapping("/signin")
    public String signinPage(Model model) { model.addAttribute("form", new SigninForm()); return "auth/signin"; }

    @PostMapping("/signin")
    public String signin(@Valid @ModelAttribute("form") SigninForm form, BindingResult errors, HttpServletRequest request, HttpServletResponse response) {
        if (errors.hasErrors()) return "auth/signin";
        String ip = AuthRateLimiter.clientIp(request);
        String email = AuthRateLimiter.normalizeEmail(form.getEmail());
        var attempt = limiter.tryLogin(ip, email);
        if (attempt.isEmpty()) {
            response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
            errors.reject("throttled", LOGIN_THROTTLED);
            return "auth/signin";
        }
        try {
            Authentication authentication = authenticationManager.authenticate(
                    new UsernamePasswordAuthenticationToken(email, form.getPassword()));
            limiter.loginSucceeded(attempt.get(), ip, email);
            // Renew the pre-login state: drop any HTTP session (flash/CSRF leftovers) and rotate the JWT.
            HttpSession session = request.getSession(false);
            if (session != null) session.invalidate();
            tokens.cookie(response, tokens.rotate(request, authentication));
            return "redirect:/catalog";
        } catch (org.springframework.security.core.AuthenticationException ex) {
            // The reserved attempt stays counted as a failure.
            errors.reject("invalid", "Email or password is incorrect");
            return "auth/signin";
        }
    }

    @PostMapping("/signout")
    public String signout(HttpServletRequest request, HttpServletResponse response) {
        tokens.logout(request, response);
        return "redirect:/signin?logout";
    }

    @PostMapping("/signout-all")
    public String signoutAll(Authentication authentication, HttpServletRequest request, HttpServletResponse response) {
        tokens.logoutEverywhere(authentication.getName(), request, response);
        return "redirect:/signin?signedOutEverywhere";
    }

    public static class SignupForm {
        @NotBlank @Size(max=120) private String name;
        @NotBlank @Email @Size(max=254) private String email;
        @NotBlank @Size(min=8,max=72) private String password;
        public String getName(){return name;} public void setName(String v){name=v;}
        public String getEmail(){return email;} public void setEmail(String v){email=v;}
        public String getPassword(){return password;} public void setPassword(String v){password=v;}
    }
    public static class SigninForm {
        @NotBlank @Email @Size(max=254) private String email;
        @NotBlank @Size(max=72) private String password;
        public String getEmail(){return email;} public void setEmail(String v){email=v;}
        public String getPassword(){return password;} public void setPassword(String v){password=v;}
    }
}
