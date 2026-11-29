package com.example.EPustok.market;
import org.springframework.data.domain.Limit;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.util.Optional;
import java.util.List;

/**
 * Book finders load the category in the same query (EntityGraph) so catalog and home pages do not issue one extra
 * select per book. Book.category stays EAGER, so findById and other owners' code are unchanged.
 */
public interface Books extends JpaRepository<Book,Long>, JpaSpecificationExecutor<Book> {
    @EntityGraph(attributePaths = "category")
    List<Book> findBySellerId(Long sellerId);

    boolean existsByCategoryId(Long categoryId);

    @EntityGraph(attributePaths = "category")
    Page<Book> findAll(Specification<Book> spec, Pageable pageable);

    /** The condition shared by the queries below: an enabled owner with an APPROVED seller profile. */
    String SELLABLE = "exists (select p.id from SellerProfile p where p.id = b.sellerId and p.status = 'APPROVED') "
            + "and exists (select u.id from User u where u.id = b.sellerId and u.enabled = true)";

    /** Newest books that can be bought. */
    @EntityGraph(attributePaths = "category")
    @Query("select b from Book b where " + SELLABLE + " order by b.id desc")
    List<Book> findNewestVisible(Limit limit);

    /** The book, only if it can be bought. */
    @EntityGraph(attributePaths = "category")
    @Query("select b from Book b where b.id = :id and " + SELLABLE)
    Optional<Book> findVisibleById(@Param("id") long id);
}
