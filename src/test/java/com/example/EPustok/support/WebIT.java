package com.example.EPustok.support;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;

import java.math.BigDecimal;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/**
 * Real application on real PostgreSQL, driven through MockMvc with the security chain and Thymeleaf. Tests commit
 * their rows, so every helper creates uniquely named data.
 */
public abstract class WebIT extends PostgresIT {

    /** A stored account; role is the kind of account (BUYER, MERCHANT or ADMIN), see {@link #rolesOf}. */
    public record Person(long id, String email, String name, String role) {}

    @Autowired protected WebApplicationContext context;
    @Autowired protected JdbcTemplate jdbc;
    protected MockMvc mvc;

    @BeforeEach void buildMvc() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    @AfterEach void signOut() {
        SecurityContextHolder.clearContext();
    }

    protected static String unique(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().substring(0, 8);
    }

    protected Person person(String role) {
        String name = unique(role.toLowerCase());
        String email = name + "@example.com";
        Long id = jdbc.queryForObject(
                "INSERT INTO identity_users(name,email,password_hash) VALUES (?,?,'test-only') RETURNING id",
                Long.class, name, email);
        for (String granted : rolesOf(role)) {
            jdbc.update("INSERT INTO identity_user_roles(user_id,role_name) VALUES (?,?)", id, granted);
        }
        return new Person(id, email, name, role);
    }

    /** The roles an account of this kind holds: a seller is a buyer too. */
    protected static String[] rolesOf(String kind) {
        return kind.equals("MERCHANT") ? new String[] {"BUYER", "MERCHANT"} : new String[] {kind};
    }

    protected Person buyer() {
        return person("BUYER");
    }

    protected Person admin() {
        return person("ADMIN");
    }

    protected Person seller() {
        Person seller = person("MERCHANT");
        jdbc.update("INSERT INTO seller_profile(id,shop_name,phone,address,status) VALUES (?,?,'01234567890','Dhaka','APPROVED')",
                seller.id(), unique("shop"));
        return seller;
    }

    protected long category() {
        return jdbc.queryForObject("INSERT INTO category(name) VALUES (?) RETURNING id", Long.class, unique("category"));
    }

    protected long book(Person seller, String title, String price, int stock) {
        return jdbc.queryForObject(
                "INSERT INTO book(seller_id,title,author,price,stock,category_id) VALUES (?,?,'Author',?,?,?) RETURNING id",
                Long.class, seller.id(), title, new BigDecimal(price), stock, category());
    }

    protected long resell(Person owner, String title, String price) {
        return jdbc.queryForObject(
                "INSERT INTO marketplace_resell_listings(user_id,listing_type,title,author,book_condition,price) VALUES (?,'RESELL',?,'Author','GOOD',?) RETURNING id",
                Long.class, owner.id(), title, new BigDecimal(price));
    }

    protected long exchange(Person owner, String title) {
        return jdbc.queryForObject(
                "INSERT INTO marketplace_resell_listings(user_id,listing_type,title,author,book_condition,desired_book) VALUES (?,'EXCHANGE',?,'Author','GOOD','Anything') RETURNING id",
                Long.class, owner.id(), title);
    }

    protected void cartBook(Person buyer, long book, int quantity) {
        jdbc.update("INSERT INTO cart_item(user_id,book_id,quantity) VALUES (?,?,?)", buyer.id(), book, quantity);
    }

    protected void cartListing(Person buyer, long listing) {
        jdbc.update("INSERT INTO resell_cart_item(user_id,listing_id) VALUES (?,?)", buyer.id(), listing);
    }

    protected int stock(long book) {
        return jdbc.queryForObject("SELECT stock FROM book WHERE id=?", Integer.class, book);
    }

    protected String text(String sql, Object... args) {
        return jdbc.queryForObject(sql, String.class, args);
    }

    /** Signs the current thread in as this person, for calling secured services directly. */
    protected static void signIn(Person person) {
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(new UsernamePasswordAuthenticationToken(person.email(), "n/a",
                java.util.Arrays.stream(rolesOf(person.role()))
                        .map(role -> new SimpleGrantedAuthority("ROLE_" + role)).toList()));
        SecurityContextHolder.setContext(context);
    }

    protected static <T> T as(Person person, Supplier<T> action) {
        signIn(person);
        try {
            return action.get();
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    protected static void run(Person person, Runnable action) {
        as(person, () -> {
            action.run();
            return null;
        });
    }

    protected static RequestPostProcessor signedIn(Person person) {
        return user(person.email()).roles(rolesOf(person.role()));
    }

    /** GET as this person, expecting 200, returning the rendered HTML. */
    protected String page(Person person, String url) throws Exception {
        var response = mvc.perform(MockMvcRequestBuilders.get(url).with(signedIn(person))).andReturn().getResponse();
        if (response.getStatus() != 200) {
            throw new AssertionError("GET " + url + " returned " + response.getStatus());
        }
        return response.getContentAsString();
    }

    protected static MockHttpServletRequestBuilder form(Person person, String url, Object... vars) {
        return MockMvcRequestBuilders.post(url, vars).with(signedIn(person))
                .with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf());
    }
}
