package com.example.EPustok.market;

import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface BookImages extends JpaRepository<BookImage, Long> {
    @Query("select i.bookId from BookImage i where i.bookId in :ids")
    List<Long> findBookIdsWithImages(@Param("ids") Collection<Long> ids);
}
