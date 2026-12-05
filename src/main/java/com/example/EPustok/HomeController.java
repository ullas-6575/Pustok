package com.example.EPustok;

import com.example.EPustok.identity.User;
import com.example.EPustok.identity.UserRepository;
import com.example.EPustok.market.Books;
import com.example.EPustok.market.Categories;
import org.springframework.data.domain.Limit;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;

@Controller
public class HomeController {
    private final Books books;
    private final Categories categories;

    private final UserRepository users;

    public HomeController(Books books, Categories categories, UserRepository users) {
        this.books = books;
        this.categories = categories;
        this.users = users;
    }

    @GetMapping("/")
    public String home(Authentication authentication, Model model) {
        model.addAttribute("books", books.findNewestVisible(Limit.of(12)));
        model.addAttribute("categories", categories.findAll());
        String email = authentication.getName();
        // A seller is not offered "Add to cart" on their own books.
        model.addAttribute("currentUserId", users.findByEmailIgnoreCase(email).map(User::getId).orElse(null));
        model.addAttribute("email", email);
        model.addAttribute("displayName", email.contains("@") ? email.substring(0, email.indexOf('@')) : email);
        return "home";
    }
}
