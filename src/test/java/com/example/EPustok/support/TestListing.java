package com.example.EPustok.support;

import java.math.BigDecimal;
import lombok.Builder;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Test-data builder (Lombok @Builder) for a used book listed for sale. A test states only what matters to it; the
 * rest keeps a valid default. insert() writes the row and returns its id.
 */
@Builder
public class TestListing {
    private final long ownerId;
    @Builder.Default private final String title = "Used book";
    @Builder.Default private final BigDecimal price = new BigDecimal("100.00");
    /** null means no category. */
    private final Long categoryId;

    public long insert(JdbcTemplate jdbc) {
        return jdbc.queryForObject(
                "INSERT INTO marketplace_resell_listings(user_id,listing_type,title,author,book_condition,price,category_id) VALUES (?,'RESELL',?,'Author','GOOD',?,?) RETURNING id",
                Long.class, ownerId, title, price, categoryId);
    }
}
