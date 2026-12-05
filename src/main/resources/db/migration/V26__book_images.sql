CREATE TABLE book_image (
    book_id BIGINT PRIMARY KEY REFERENCES book(id) ON DELETE CASCADE,
    content_type VARCHAR(30) NOT NULL CHECK (content_type = 'image/jpeg'),
    data BYTEA NOT NULL,
    CHECK (octet_length(data) BETWEEN 1 AND 2097152)
);
