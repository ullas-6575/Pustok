package com.example.EPustok.market;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "book_image")
public class BookImage {
    @Id
    @Column(name = "book_id")
    private Long bookId;

    @Column(name = "content_type", nullable = false, length = 30)
    private String contentType;

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(nullable = false)
    private byte[] data;

    protected BookImage() {}

    public BookImage(Long bookId, byte[] data) {
        this.bookId = bookId;
        this.contentType = "image/jpeg";
        this.data = data;
    }

    public Long getBookId() { return bookId; }
    public String getContentType() { return contentType; }
    public byte[] getData() { return data; }
}
