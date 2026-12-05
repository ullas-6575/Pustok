package com.example.EPustok.demo;

import static com.example.EPustok.order.OrderTracking.Status.DELIVERED;
import static com.example.EPustok.order.OrderTracking.Status.DELIVERY_FAILED;
import static com.example.EPustok.order.OrderTracking.Status.PROCESSING;
import static com.example.EPustok.order.OrderTracking.Status.RETURNED;
import static com.example.EPustok.order.OrderTracking.Status.SHIPPED;

import com.example.EPustok.cart.CartService;
import com.example.EPustok.chat.ChatService;
import com.example.EPustok.chat.ExchangeConversation;
import com.example.EPustok.chat.ExchangeConversations;
import com.example.EPustok.identity.AdminService;
import com.example.EPustok.identity.RegistrationService;
import com.example.EPustok.identity.Role;
import com.example.EPustok.identity.User;
import com.example.EPustok.identity.UserRepository;
import com.example.EPustok.market.Book;
import com.example.EPustok.market.Books;
import com.example.EPustok.market.Categories;
import com.example.EPustok.market.Category;
import com.example.EPustok.market.MarketService;
import com.example.EPustok.market.ResellListing;
import com.example.EPustok.market.ResellListings;
import com.example.EPustok.notification.NotificationDispatcher;
import com.example.EPustok.notification.NotificationService;
import com.example.EPustok.order.CheckoutService;
import com.example.EPustok.order.OrderRefunds;
import com.example.EPustok.order.OrderState;
import com.example.EPustok.order.OrderTracking;
import com.example.EPustok.order.ShipmentService;
import com.example.EPustok.payment.GatewayCallback;
import com.example.EPustok.payment.PaymentGatewayFactory;
import com.example.EPustok.payment.PaymentService;
import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Fills an empty local database with demonstration data, only when the "demo" profile is active.
 *
 * <ul>
 * <li>Safety: refuses to start unless the database host is local ({@link DemoDatabaseGuard}).</li>
 * <li>Transactional: everything is written in one transaction, so a failure leaves nothing behind.</li>
 * <li>Idempotent: the demo admin account marks the data as present; later starts write nothing.</li>
 * </ul>
 *
 * Carts, orders, payments, shipments, offers, messages and account changes go through the application services,
 * signed in as the account that would do them, so their rules hold. Categories, books and listings have no service
 * and are saved through their repositories. Only the order and payment dates are set with SQL.
 */
@Component
@Profile("demo")
class DemoDataSeeder implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(DemoDataSeeder.class);
    /** Advisory lock key: two instances starting together seed one after the other. */
    private static final long LOCK_KEY = 0x5055_5354_4F4BL;

    private final DataSource dataSource;
    private final TransactionTemplate transaction;
    private final EntityManager entityManager;
    private final JdbcTemplate jdbc;
    private final UserRepository users;
    private final RegistrationService registration;
    private final AdminService accounts;
    private final MarketService market;
    private final Categories categories;
    private final Books books;
    private final ResellListings listings;
    private final ExchangeConversations conversations;
    private final ChatService chat;
    private final CartService cart;
    private final CheckoutService checkout;
    private final PaymentService payments;
    private final PaymentGatewayFactory gateways;
    private final OrderTracking tracking;
    private final ShipmentService shipments;
    private final OrderRefunds refunds;
    private final NotificationDispatcher dispatcher;
    private final NotificationService notifications;
    private final String configuredPassword;

    DemoDataSeeder(DataSource dataSource, PlatformTransactionManager transactions, EntityManager entityManager,
            JdbcTemplate jdbc, UserRepository users, RegistrationService registration, AdminService accounts,
            MarketService market, Categories categories, Books books, ResellListings listings,
            ExchangeConversations conversations, ChatService chat, CartService cart, CheckoutService checkout,
            PaymentService payments, PaymentGatewayFactory gateways, OrderTracking tracking, ShipmentService shipments,
            OrderRefunds refunds,
            NotificationDispatcher dispatcher, NotificationService notifications,
            @Value("${DEMO_PASSWORD:}") String configuredPassword) {
        this.dataSource = dataSource;
        this.transaction = new TransactionTemplate(transactions);
        this.entityManager = entityManager;
        this.jdbc = jdbc;
        this.users = users;
        this.registration = registration;
        this.accounts = accounts;
        this.market = market;
        this.categories = categories;
        this.books = books;
        this.listings = listings;
        this.conversations = conversations;
        this.chat = chat;
        this.cart = cart;
        this.checkout = checkout;
        this.payments = payments;
        this.gateways = gateways;
        this.tracking = tracking;
        this.shipments = shipments;
        this.refunds = refunds;
        this.dispatcher = dispatcher;
        this.notifications = notifications;
        this.configuredPassword = configuredPassword;
    }

    @Override
    public void run(ApplicationArguments args) throws SQLException {
        // Checked against the URL of a real connection, before any statement is run.
        try (Connection connection = dataSource.getConnection()) {
            DemoDatabaseGuard.requireLocal(connection.getMetaData().getURL());
        }
        Boolean created = transaction.execute(status -> {
            jdbc.execute("SELECT pg_advisory_xact_lock(" + LOCK_KEY + ")");
            if (users.existsByEmailIgnoreCase(DemoData.ADMIN)) {
                return false;
            }
            new Seed().create();
            return true;
        });
        if (!Boolean.TRUE.equals(created)) {
            log.info("Demo data is already present; nothing was written.");
            return;
        }
        markOlderNotificationsRead();
        log.info("Demo data created. Accounts are listed in docs/demo-data.md.");
    }

    private String password() {
        String password = configuredPassword == null || configuredPassword.isBlank()
                ? DemoData.DEFAULT_PASSWORD : configuredPassword;
        if (password.length() < 8 || password.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new IllegalStateException("DEMO_PASSWORD must have at least 8 characters and at most 72 UTF-8 bytes");
        }
        return password;
    }

    /** Leaves each account's two newest notifications unread, so both states are visible. */
    private void markOlderNotificationsRead() {
        // Notifications are written on a background thread after the seed commits.
        if (!dispatcher.awaitIdle(Duration.ofSeconds(60))) {
            log.warn("Demo notifications were still being written; none were marked as read.");
            return;
        }
        List<String> emails = jdbc.queryForList(
                "SELECT email FROM identity_users WHERE email LIKE ? ORDER BY id", String.class, "%" + DemoData.DOMAIN);
        transaction.executeWithoutResult(status -> emails.forEach(email -> signedIn(email, () -> {
            var newestFirst = notifications.page(email, 0).items();
            newestFirst.stream().skip(2).forEach(item -> notifications.markRead(email, item.id()));
            return null;
        })));
    }

    private <T> T signedIn(String email, Supplier<T> action) {
        User user = users.findByEmailIgnoreCase(email).orElseThrow();
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(new UsernamePasswordAuthenticationToken(email, null,
                user.getRoles().stream().map(role -> new SimpleGrantedAuthority("ROLE_" + role.name())).toList()));
        SecurityContextHolder.setContext(context);
        try {
            return action.get();
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    /** One seeding run. Lives only inside the seeding transaction. */
    private final class Seed {
        private final Map<String, Long> ids = new HashMap<>();
        private final Map<String, String> names = new HashMap<>();
        private final Map<String, Long> categoryIds = new HashMap<>();
        private final Map<String, Long> bookIds = new LinkedHashMap<>();
        private final Map<UUID, Integer> orderAgeHours = new LinkedHashMap<>();

        void create() {
            if (!gateways.isMockEnabled() || !gateways.isBkashEnabled() || !gateways.isNagadEnabled()) {
                throw new IllegalStateException("Demo data needs the demo payment gateways: set "
                        + "PAYMENT_MOCK_ENABLED, PAYMENT_BKASH_ENABLED and PAYMENT_NAGAD_ENABLED to true.");
            }
            accounts(password());
            sellers();
            catalog();
            Map<String, Long> used = usedBooks();
            exchanges();
            disableAccount();
            orders(used);
            carts(used);
            dateOrders();
        }

        private void accounts(String password) {
            User admin = registration.register("Demo Admin", DemoData.ADMIN, password);
            admin.replaceRoles(java.util.EnumSet.of(Role.ADMIN));
            remember("admin", admin);
            List<DemoData.Account> everyone = new ArrayList<>();
            DemoData.APPROVED_SELLERS.forEach(a -> everyone.add(a.account()));
            DemoData.PENDING_APPLICANTS.forEach(a -> everyone.add(a.account()));
            everyone.add(DemoData.REJECTED_APPLICANT.account());
            everyone.addAll(DemoData.BUYERS);
            everyone.add(DemoData.DISABLED);
            everyone.forEach(a -> remember(a.key(), registration.register(a.name(), a.email(), password)));
        }

        private void remember(String key, User user) {
            ids.put(key, user.getId());
            names.put(key, user.getName());
        }

        private void sellers() {
            for (var seller : DemoData.APPROVED_SELLERS) {
                apply(seller);
                decide(seller, true);
            }
            DemoData.PENDING_APPLICANTS.forEach(this::apply);
            apply(DemoData.REJECTED_APPLICANT);
            decide(DemoData.REJECTED_APPLICANT, false);
        }

        private void apply(DemoData.Applicant applicant) {
            String key = applicant.account().key();
            act(key, () -> market.apply(email(key), applicant.shop(), DemoData.PHONE, applicant.address()));
        }

        private void decide(DemoData.Applicant applicant, boolean approve) {
            act("admin", () -> market.decide(ids.get(applicant.account().key()), approve));
        }

        private void catalog() {
            sync();
            Map<String, Category> byName = new HashMap<>();
            categories.findAll().forEach(c -> byName.put(c.getName(), c));
            for (String name : DemoData.CATEGORIES) {
                Category category = byName.computeIfAbsent(name, n -> categories.save(new Category(n)));
                categoryIds.put(name, category.getId());
            }
            for (var entry : DemoData.BOOKS) {
                Book book = new Book(ids.get(entry.seller()));
                book.update(entry.title(), entry.author(), new BigDecimal(entry.price()), entry.stock(),
                        byName.get(entry.category()));
                bookIds.put(entry.title(), books.save(book).getId());
            }
            sync();
        }

        private Map<String, Long> usedBooks() {
            Map<String, Long> used = new HashMap<>();
            resell(used, "buyer3", "Introduction to Algorithms (3rd edition)", "Cormen et al.", "GOOD", "700.00",
                    "Some highlighting in the first chapters.", "Textbooks");
            resell(used, "buyer2", "Clean Code (used)", "Robert C. Martin", "LIKE_NEW", "500.00",
                    "Read once.", "Textbooks");
            resell(used, "buyer4", "Sapiens (paperback)", "Yuval Noah Harari", "FAIR", "300.00",
                    "Cover is creased.", "History");
            resell(used, "buyer1", "The Alchemist", "Paulo Coelho", "GOOD", "220.00", "", "Fiction");
            resell(used, "buyer5", "Himu Collection", "Humayun Ahmed", "GOOD", "450.00",
                    "Three novels in one volume.", "Bangla Literature");
            resell(used, "seller2", "Rich Dad Poor Dad", "Robert T. Kiyosaki", "FAIR", "180.00", "", "Business");
            resell(used, "buyer6", "Calculus", "James Stewart", "GOOD", "800.00", "Solutions not included.",
                    "Textbooks");
            resell(used, "buyer2", "Physics for Scientists and Engineers", "Raymond Serway", "FAIR", "650.00", "",
                    "Textbooks");
            resell(used, "buyer4", "Feluda Collection, Volume 1", "Satyajit Ray", "LIKE_NEW", "520.00", "",
                    "Bangla Literature");
            resell(used, "buyer3", "Digital Logic and Computer Design", "M. Morris Mano", "GOOD", "380.00", "",
                    "Textbooks");
            resell(used, "buyer1", "Aranyak", "Bibhutibhushan Bandyopadhyay", "GOOD", "200.00", "",
                    "Bangla Literature");
            resell(used, "buyer5", "Organic Chemistry", "Morrison and Boyd", "FAIR", "600.00", "", "Science");
            resell(used, "buyer6", "Ami Topu", "Muhammed Zafar Iqbal", "GOOD", "150.00", "", "Children");
            resell(used, "seller1", "Dune", "Frank Herbert", "LIKE_NEW", "420.00", "", "Fiction");
            resell(used, "buyer2", "The Pragmatic Programmer", "Hunt and Thomas", "GOOD", "700.00", "", "Textbooks");
            resell(used, "buyer4", "Brave New World", "Aldous Huxley", "GOOD", "260.00", "", "Fiction");
            resell(used, "buyer3", "Dipu Number Two", "Muhammed Zafar Iqbal", "FAIR", "170.00", "", "Children");
            resell(used, "buyer5", "Linear Algebra and Its Applications", "Gilbert Strang", "GOOD", "550.00", "",
                    null);
            resell(used, "disabled", "School Atlas", "Various", "FAIR", "120.00",
                    "Hidden: its owner's account is disabled.", null);
            // Closed by its owner without a sale.
            long withdrawn = used.get("Digital Logic and Computer Design");
            act("buyer3", () -> market.closeResell(email("buyer3"), withdrawn));
            return used;
        }

        private void resell(Map<String, Long> used, String owner, String title, String author, String condition,
                String price, String notes, String category) {
            ResellListing listing = new ResellListing(ids.get(owner), "RESELL", title, author, condition,
                    new BigDecimal(price), null, notes);
            listing.categorize(category == null ? null : categoryIds.get(category));
            used.put(title, listings.save(listing).getId());
        }

        private long exchange(String owner, String title, String author, String desired) {
            sync();
            return listings.save(new ResellListing(ids.get(owner), "EXCHANGE", title, author, "GOOD", null, desired,
                    "Open to meeting on campus.")).getId();
        }

        private long offer(String offerer, long listing, String title, String author) {
            return as(offerer, () -> market.makeExchangeOffer(email(offerer), listing, title, author).getId());
        }

        /** Offers in every state, with a chat between the two parties of most of them. */
        private void exchanges() {
            // Accepted; the competing offer is declined automatically.
            long wood = exchange("buyer1", "Norwegian Wood", "Haruki Murakami", "Another Murakami novel");
            long kafka = offer("buyer2", wood, "Kafka on the Shore", "Haruki Murakami");
            offer("buyer4", wood, "The Stranger", "Albert Camus");
            long woodChat = conversation(wood, "buyer1", "buyer2");
            say("buyer2", woodChat, "Hi! I can offer Kafka on the Shore. It is in good condition.");
            say("buyer1", woodChat, "That sounds great. Can we meet at the central library?");
            say("buyer2", woodChat, "Yes, Thursday afternoon works for me.");
            act("buyer1", () -> market.acceptExchangeOffer(email("buyer1"), kafka));

            // Two open offers.
            long hobbit = exchange("buyer2", "The Hobbit", "J. R. R. Tolkien", "A fantasy classic");
            offer("buyer1", hobbit, "A Wizard of Earthsea", "Ursula K. Le Guin");
            offer("buyer5", hobbit, "The Last Unicorn", "Peter S. Beagle");
            long hobbitChat = conversation(hobbit, "buyer2", "buyer1");
            say("buyer1", hobbitChat, "Would you take A Wizard of Earthsea for The Hobbit?");
            say("buyer2", hobbitChat, "Maybe. How old is your copy?");

            // One declined, one still open.
            long holmes = exchange("buyer3", "The Adventures of Sherlock Holmes", "Arthur Conan Doyle",
                    "A detective novel");
            long declined = offer("buyer6", holmes, "The Hound of Death", "Agatha Christie");
            offer("buyer4", holmes, "And Then There Were None", "Agatha Christie");
            act("buyer3", () -> market.rejectExchangeOffer(email("buyer3"), declined));
            long holmesChat = conversation(holmes, "buyer3", "buyer4");
            say("buyer4", holmesChat, "My copy of And Then There Were None is almost new.");
            say("buyer3", holmesChat, "Nice. I will decide this week.");
            say("buyer4", holmesChat, "No hurry, just let me know.");

            // Withdrawn by the offerer.
            long farm = exchange("buyer4", "Animal Farm", "George Orwell", "Any modern classic");
            long withdrawn = offer("buyer3", farm, "Of Mice and Men", "John Steinbeck");
            act("buyer3", () -> market.withdrawExchangeOffer(email("buyer3"), withdrawn));

            // No offers yet.
            exchange("buyer5", "Deshe Bideshe", "Syed Mujtaba Ali", "A travel book");

            // A seller's listing with an open offer.
            long ai = exchange("seller3", "Artificial Intelligence: A Modern Approach", "Russell and Norvig",
                    "A machine learning textbook");
            offer("buyer1", ai, "Pattern Recognition and Machine Learning", "Christopher Bishop");
            long aiChat = conversation(ai, "seller3", "buyer1");
            say("buyer1", aiChat, "I have Bishop's book. Is your edition the fourth?");
            say("seller3", aiChat, "Yes, the fourth edition.");

            // Closed without a trade, which declines its open offer.
            long kite = exchange("buyer6", "The Kite Runner", "Khaled Hosseini", "Historical fiction");
            offer("buyer2", kite, "The Book Thief", "Markus Zusak");
            act("buyer6", () -> market.closeResell(email("buyer6"), kite));

            // A second completed trade.
            long hajar = exchange("buyer6", "Hajar Bachhar Dhare", "Zahir Raihan", "A Bangla novel");
            long accepted = offer("buyer5", hajar, "Chilekothar Sepai", "Akhteruzzaman Elias");
            long hajarChat = conversation(hajar, "buyer6", "buyer5");
            say("buyer5", hajarChat, "I can swap Chilekothar Sepai for it.");
            say("buyer6", hajarChat, "Deal. I will accept the offer.");
            say("buyer5", hajarChat, "Thank you!");
            act("buyer6", () -> market.acceptExchangeOffer(email("buyer6"), accepted));
        }

        private long conversation(long listing, String owner, String offerer) {
            sync();
            return conversations.save(new ExchangeConversation(listing, ids.get(owner), ids.get(offerer))).getId();
        }

        /** Each demo account sends at most five messages in total: the chat rate limit applies here too. */
        private void say(String sender, long conversation, String text) {
            act(sender, () -> chat.sendMessage(email(sender), conversation, text));
        }

        private void disableAccount() {
            act("admin", () -> accounts.setEnabled(ids.get("disabled"), false));
        }

        private void orders(Map<String, Long> used) {
            // Delivered, cash on delivery, three sellers including a used book.
            UUID first = order("buyer1", "COD", null, Map.of("Gitanjali", 2, "Atomic Habits", 1),
                    used.get("Introduction to Algorithms (3rd edition)"));
            deliver(first, "seller1", "seller2", "buyer3");
            age(first, 240);

            // Paid by test card; one seller has shipped, the other is still packing.
            UUID mixed = order("buyer2", "MOCK", null, Map.of("Clean Code", 1, "Nineteen Eighty-Four", 2));
            ship(mixed, "seller3");
            process(mixed, "seller1");
            age(mixed, 50);

            // bKash payment waiting for an admin.
            age(order("buyer3", "BKASH", null, Map.of("Sapiens", 1)), 3);

            // Nagad payment that the admin marked as failed.
            UUID failed = order("buyer4", "NAGAD", null, Map.of("Matilda", 2));
            act("admin", () -> payments.fail(failed, attempt(failed)));
            age(failed, 2);

            // Nagad payment that the admin confirmed.
            UUID confirmed = order("buyer1", "NAGAD", null, Map.of("Database System Concepts", 1));
            act("admin", () -> payments.confirm(confirmed, attempt(confirmed)));
            age(confirmed, 30);

            // New cash on delivery order.
            age(order("buyer2", "COD", null, Map.of("The Little Prince", 1)), 1);

            // Declined test card.
            age(order("buyer5", "MOCK", "DECLINE", Map.of("Design Patterns", 1)), 1);

            // Shipped, cash still to be collected.
            UUID shipped = order("buyer4", "COD", null, Map.of("Deep Work", 2));
            ship(shipped, "seller2");
            age(shipped, 72);

            // Delivered, two sellers.
            UUID delivered = order("buyer5", "MOCK", null,
                    Map.of("Pather Panchali", 1, "Harry Potter and the Philosopher's Stone", 1));
            deliver(delivered, "seller1", "seller4");
            age(delivered, 170);

            // Cancelled by the buyer.
            UUID byBuyer = order("buyer6", "COD", null, Map.of("Lalsalu", 3));
            act("buyer6", () -> tracking.cancel(email("buyer6"), byBuyer));
            age(byBuyer, 120);

            // Cancelled by the admin while unpaid; the used book becomes available again.
            UUID byAdmin = order("buyer3", "BKASH", null, Map.of("Operating System Concepts", 1),
                    used.get("Calculus"));
            act("admin", () -> tracking.cancelUnpaid(byAdmin));
            age(byAdmin, 96);

            // Delivered bKash order with a used book.
            UUID resale = order("buyer6", "BKASH", null, Map.of("Zero to One", 1), used.get("Clean Code (used)"));
            act("admin", () -> payments.confirm(resale, attempt(resale)));
            deliver(resale, "seller2", "buyer2");
            age(resale, 144);

            // Processing, with a used book.
            UUID processing = order("buyer2", "COD", null, Map.of("Cosmos", 1), used.get("Sapiens (paperback)"));
            process(processing, "seller3", "buyer4");
            age(processing, 26);

            // A seller buying from another seller.
            UUID sellerBuys = order("seller1", "MOCK", null, Map.of("Introduction to Algorithms", 1));
            deliver(sellerBuys, "seller3");
            age(sellerBuys, 200);

            // Shipped and paid.
            UUID inTransit = order("buyer1", "MOCK", null, Map.of("Thinking, Fast and Slow", 1));
            ship(inTransit, "seller2");
            age(inTransit, 20);

            refundedAndReturnedOrders(used);
        }

        private void refundedAndReturnedOrders(Map<String, Long> used) {
            // Paid, then cancelled with a refund before anything shipped: stock and the used book come back.
            UUID refunded = order("buyer5", "MOCK", null, Map.of("The Selfish Gene", 1), used.get("Aranyak"));
            process(refunded, "seller3");
            act("admin", () -> refunds.cancelAndRefund(email("admin"), refunded,
                    "The buyer ordered the wrong books."));
            age(refunded, 60);

            // Cash on delivery that could not be delivered and came back: nothing was collected.
            UUID returned = order("buyer6", "COD", null, Map.of("Shesher Kobita", 1));
            ship(returned, "seller1");
            fail(returned, "seller1", "Nobody answered at the address.");
            act("admin", () -> shipments.adminAdvance(returned, ids.get("seller1"), RETURNED));
            age(returned, 90);

            // Paid on the simulated bKash page; one parcel arrived, the other came back and was refunded.
            UUID partly = order("buyer4", "BKASH", null, Map.of("Abol Tabol", 2, "Poor Economics", 1));
            payOnSimulatedPage("buyer4", partly);
            deliver(partly, "seller2");
            ship(partly, "seller4");
            fail(partly, "seller4", "The phone number could not be reached.");
            act("admin", () -> shipments.adminAdvance(partly, ids.get("seller4"), RETURNED));
            act("admin", () -> refunds.refundShipment(email("admin"), partly, ids.get("seller4"),
                    OrderState.RETURNED, "The parcel came back undelivered."));
            age(partly, 110);

            // A failed delivery whose parcel is still on its way back.
            UUID onTheWay = order("buyer3", "COD", null, Map.of("Nondito Noroke", 1));
            ship(onTheWay, "seller1");
            fail(onTheWay, "seller1", "The address was incomplete.");
            age(onTheWay, 40);
        }

        private void fail(UUID order, String seller, String reason) {
            act(seller, () -> shipments.advance(email(seller), order, DELIVERY_FAILED, reason));
        }

        private void payOnSimulatedPage(String buyer, UUID order) {
            act(buyer, () -> {
                var page = payments.simulatedCheckout(email(buyer), order).orElseThrow();
                var success = page.outcomes().stream()
                        .filter(o -> o.outcome() == GatewayCallback.Outcome.SUCCESS).findFirst().orElseThrow();
                payments.handleCallback(email(buyer), order, success.fields());
            });
        }

        private UUID order(String buyer, String gateway, String testCard, Map<String, Integer> newBooks,
                Long... usedBooks) {
            String email = email(buyer);
            // Sorted, so the order lines are written in the same sequence on every run.
            newBooks.entrySet().stream().sorted(Map.Entry.comparingByKey())
                    .forEach(line -> act(buyer, () -> cart.add(email, bookIds.get(line.getKey()), line.getValue())));
            for (Long listing : usedBooks) {
                act(buyer, () -> cart.addResell(email, listing));
            }
            UUID id = as(buyer, () -> checkout.place(email, names.get(buyer), DemoData.PHONE,
                    "Room 214, Student Hall, Khulna", UUID.randomUUID(), null, gateway).orderId());
            act(buyer, () -> payments.pay(email, id, gateway, "demo-" + id, testCard));
            return id;
        }

        /** The version of the order's payment, as the admin page posts it. Call only while signed in as admin. */
        private long attempt(UUID order) {
            return payments.paymentForAdmin(order).orElseThrow().version();
        }

        private void process(UUID order, String... sellers) {
            for (String seller : sellers) {
                act(seller, () -> shipments.advance(email(seller), order, PROCESSING));
            }
        }

        private void ship(UUID order, String... sellers) {
            process(order, sellers);
            for (String seller : sellers) {
                act(seller, () -> shipments.advance(email(seller), order, SHIPPED));
            }
        }

        private void deliver(UUID order, String... sellers) {
            ship(order, sellers);
            for (String seller : sellers) {
                act("admin", () -> shipments.adminAdvance(order, ids.get(seller), DELIVERED));
            }
        }

        private void carts(Map<String, Long> used) {
            addToCart("buyer1", "Atomic Habits", 1);
            addToCart("buyer1", "Matilda", 2);
            act("buyer1", () -> cart.addResell(email("buyer1"), used.get("Himu Collection")));
            addToCart("buyer3", "Gitanjali", 1);
            addToCart("buyer6", "A Brief History of Time", 1);
            act("buyer6", () -> cart.addResell(email("buyer6"), used.get("The Alchemist")));
            addToCart("seller2", "Pride and Prejudice", 1);
        }

        private void addToCart(String buyer, String title, int quantity) {
            act(buyer, () -> cart.add(email(buyer), bookIds.get(title), quantity));
        }

        private void age(UUID order, int hours) {
            orderAgeHours.put(order, hours);
        }

        /** Spreads the orders over the past days; the services always stamp the current time. */
        private void dateOrders() {
            sync();
            orderAgeHours.forEach((order, hours) -> {
                jdbc.update("UPDATE purchase_order SET created_at=CURRENT_TIMESTAMP-(? * INTERVAL '1 hour') WHERE id=?",
                        hours, order);
                jdbc.update("UPDATE payment_payments SET created_at=CURRENT_TIMESTAMP-(? * INTERVAL '1 hour') WHERE order_id=?",
                        hours, order);
            });
        }

        private String email(String key) {
            return key + DemoData.DOMAIN;
        }

        /**
         * The services mix JPA and plain SQL in one transaction here, so pending entity changes are written and
         * cached entities dropped around every call.
         */
        private void sync() {
            entityManager.flush();
            entityManager.clear();
        }

        private <T> T as(String key, Supplier<T> action) {
            sync();
            T result = signedIn(email(key), action);
            sync();
            return result;
        }

        private void act(String key, Runnable action) {
            as(key, () -> {
                action.run();
                return null;
            });
        }
    }
}
