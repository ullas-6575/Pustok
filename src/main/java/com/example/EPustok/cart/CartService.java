package com.example.EPustok.cart;

import com.example.EPustok.identity.UserRepository;
import com.example.EPustok.market.Book;
import com.example.EPustok.market.Books;
import java.math.BigDecimal;
import java.util.List;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@Transactional
@PreAuthorize("hasAnyRole('BUYER','MERCHANT')")
public class CartService {
    private final JdbcTemplate jdbc;
    private final UserRepository users;
    private final Books books;
    private final int maxQuantityPerLine;

    /** Default quantity limit. */
    public CartService(JdbcTemplate jdbc, UserRepository users, Books books) {
        this(jdbc, users, books, 20);
    }

    @Autowired
    public CartService(JdbcTemplate jdbc, UserRepository users, Books books,
                       @Value("${order.max-quantity-per-line:20}") int maxQuantityPerLine) {
        this.jdbc = jdbc;
        this.users = users;
        this.books = books;
        this.maxQuantityPerLine = maxQuantityPerLine;
    }

    private long user(String email) {
        return users.findByEmailIgnoreCase(email)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED))
                .getId();
    }

    private void lock(long id) {
        // NO KEY UPDATE: serializes this user's cart changes without blocking foreign key checks on the row.
        jdbc.queryForObject("SELECT id FROM identity_users WHERE id=? FOR NO KEY UPDATE", Long.class, id);
    }

    private Book available(long bookId, long user, int quantity) {
        if (quantity < 1) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Quantity must be positive");
        }
        if (quantity > maxQuantityPerLine) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "You can order up to " + maxQuantityPerLine + " copies of one book.");
        }
        // Only books of an enabled, approved seller can be found.
        Book b = books.findVisibleById(bookId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Book no longer available"));
        if (b.getSellerId().equals(user)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "You cannot buy your own book");
        }
        if (quantity > b.getStock()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Requested quantity exceeds available stock");
        }
        return b;
    }

    public void add(String email, long bookId, int quantity) {
        long id = user(email);
        lock(id);
        if (quantity < 1) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Quantity must be positive");
        }
        Integer current = jdbc.queryForObject(
                "SELECT COALESCE(SUM(quantity),0)::integer FROM cart_item WHERE user_id=? AND book_id=?",
                Integer.class, id, bookId);
        long total = (long) current + quantity;
        available(bookId, id, (int) Math.min(total, Integer.MAX_VALUE));
        jdbc.update(
                "INSERT INTO cart_item(user_id,book_id,quantity) VALUES (?,?,?) ON CONFLICT(user_id,book_id) DO UPDATE SET quantity=EXCLUDED.quantity",
                id, bookId, (int) total);
    }

    public void update(String email, long bookId, int quantity) {
        long id = user(email);
        lock(id);
        available(bookId, id, quantity);
        if (jdbc.update("UPDATE cart_item SET quantity=? WHERE user_id=? AND book_id=?", quantity, id, bookId) == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Cart item not found");
        }
    }

    public void remove(String email, long bookId) {
        long id = user(email);
        lock(id);
        jdbc.update("DELETE FROM cart_item WHERE user_id=? AND book_id=?", id, bookId);
    }

    public void addResell(String email, long listingId) {
        long id = user(email);
        lock(id);
        var rows = jdbc.queryForList(
                "SELECT r.user_id, r.listing_type, r.status, r.price, u.enabled AS owner_enabled FROM marketplace_resell_listings r JOIN identity_users u ON u.id=r.user_id WHERE r.id=?",
                listingId);
        if (rows.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Resell listing no longer available");
        }
        var row = rows.get(0);
        long ownerId = ((Number) row.get("user_id")).longValue();
        String type = String.valueOf(row.get("listing_type"));
        String status = String.valueOf(row.get("status"));
        if (!"RESELL".equals(type) || row.get("price") == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Only resell listings can be added to cart");
        }
        if (!"AVAILABLE".equals(status) || Boolean.FALSE.equals(row.get("owner_enabled"))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This used book is no longer available");
        }
        if (ownerId == id) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "You cannot buy your own listing");
        }
        jdbc.update(
                "INSERT INTO resell_cart_item(user_id, listing_id) VALUES (?, ?) ON CONFLICT(user_id, listing_id) DO NOTHING",
                id, listingId);
    }

    public void removeResell(String email, long listingId) {
        long id = user(email);
        lock(id);
        jdbc.update("DELETE FROM resell_cart_item WHERE user_id=? AND listing_id=?", id, listingId);
    }

    /** Cart books. available is false when the seller was disabled or is no longer approved. */
    @Transactional(readOnly = true)
    public List<Line> items(String email) {
        return jdbc.query(
                "SELECT b.id,b.title,b.author,b.price,b.stock,c.quantity,(u.enabled AND p.status='APPROVED') FROM cart_item c JOIN book b ON b.id=c.book_id JOIN identity_users u ON u.id=b.seller_id JOIN seller_profile p ON p.id=b.seller_id WHERE c.user_id=? ORDER BY b.id",
                (rs, row) -> new Line(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getBigDecimal(4), rs.getInt(5), rs.getInt(6), rs.getBoolean(7)),
                user(email));
    }

    /** Cart used books. A listing of a disabled owner reports the status UNAVAILABLE. */
    @Transactional(readOnly = true)
    public List<ResellLine> resellItems(String email) {
        return jdbc.query(
                "SELECT r.id, r.title, r.author, r.book_condition, r.price, CASE WHEN u.enabled THEN r.status ELSE 'UNAVAILABLE' END FROM resell_cart_item c JOIN marketplace_resell_listings r ON r.id=c.listing_id JOIN identity_users u ON u.id=r.user_id WHERE c.user_id=? ORDER BY r.id",
                (rs, row) -> new ResellLine(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getBigDecimal(5), rs.getString(6)),
                user(email));
    }

    /** What the buyer can currently order: unavailable lines are left out. Shown on the cart and checkout pages. */
    public static BigDecimal total(List<Line> items, List<ResellLine> resellItems) {
        BigDecimal books = items.stream().filter(Line::available).map(Line::getSubtotal)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        return resellItems.stream().filter(ResellLine::isAvailable).map(ResellLine::price)
                .reduce(books, BigDecimal::add);
    }

    @Transactional(readOnly = true)
    public int count(String email) {
        long id = user(email);
        Integer booksCount = jdbc.queryForObject(
                "SELECT COALESCE(SUM(quantity),0)::integer FROM cart_item WHERE user_id=?", Integer.class, id);
        Integer resellCount = jdbc.queryForObject(
                "SELECT COUNT(*)::integer FROM resell_cart_item WHERE user_id=?", Integer.class, id);
        return (booksCount == null ? 0 : booksCount) + (resellCount == null ? 0 : resellCount);
    }

    public record Line(long bookId, String title, String author, BigDecimal price, int stock, int quantity, boolean available) {
        /** An available line. */
        public Line(long bookId, String title, String author, BigDecimal price, int stock, int quantity) {
            this(bookId, title, author, price, stock, quantity, true);
        }

        public BigDecimal getSubtotal() {
            return price.multiply(BigDecimal.valueOf(quantity));
        }
    }

    public record ResellLine(long listingId, String title, String author, String bookCondition, BigDecimal price, String status) {
        public boolean isAvailable() {
            return "AVAILABLE".equals(status) && price != null;
        }
    }
}
