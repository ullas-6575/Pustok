package com.example.EPustok.market;

import com.example.EPustok.identity.User;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import jakarta.persistence.criteria.Subquery;
import org.springframework.data.jpa.domain.Specification;

/**
 * Who may be sold from. New books need an enabled owner with an APPROVED seller profile; used-book and exchange
 * listings need an enabled owner. Books.findVisibleById and the cart and checkout SQL apply the same rules.
 */
final class CatalogVisibility {
    private CatalogVisibility() {}

    static Specification<Book> sellableBooks() {
        return (root, query, cb) -> {
            Subquery<Long> approved = query.subquery(Long.class);
            Root<SellerProfile> profile = approved.from(SellerProfile.class);
            approved.select(profile.get("id")).where(
                    cb.equal(profile.get("id"), root.get("sellerId")),
                    cb.equal(profile.get("status"), "APPROVED"));
            return cb.and(cb.exists(approved), enabledOwner(query, cb, root.get("sellerId")));
        };
    }

    static Specification<ResellListing> sellableListings() {
        return (root, query, cb) -> enabledOwner(query, cb, root.get("userId"));
    }

    private static Predicate enabledOwner(CriteriaQuery<?> query, CriteriaBuilder cb, Expression<Long> ownerId) {
        Subquery<Long> enabled = query.subquery(Long.class);
        Root<User> user = enabled.from(User.class);
        enabled.select(user.get("id")).where(cb.equal(user.get("id"), ownerId), cb.isTrue(user.get("enabled")));
        return cb.exists(enabled);
    }
}
