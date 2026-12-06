package com.example.EPustok.market;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.multipart.MultipartFile;

@Service
public class BookImageService {
    public static final long MAX_UPLOAD_BYTES = 2 * 1024 * 1024;
    private static final int MAX_SIDE = 4000;
    private final BookImages images;
    private final Books books;

    public record StoredImage(String contentType, byte[] data) {}
    public record ProcessedImage(byte[] data) {}

    public BookImageService(BookImages images, Books books) {
        this.images = images;
        this.books = books;
    }

    public ProcessedImage prepare(MultipartFile upload) {
        if (upload == null || upload.isEmpty()) return null;
        if (upload.getSize() > MAX_UPLOAD_BYTES) throw badImage();
        try {
            byte[] source = upload.getBytes();
            if (source.length == 0 || source.length > MAX_UPLOAD_BYTES) throw badImage();
            BufferedImage decoded;
            try (ImageInputStream input = ImageIO.createImageInputStream(new ByteArrayInputStream(source))) {
                if (input == null) throw badImage();
                Iterator<ImageReader> readers = ImageIO.getImageReaders(input);
                if (!readers.hasNext()) throw badImage();
                ImageReader reader = readers.next();
                try {
                    String format = reader.getFormatName();
                    if (!format.equalsIgnoreCase("jpeg") && !format.equalsIgnoreCase("jpg")
                            && !format.equalsIgnoreCase("png")) throw badImage();
                    reader.setInput(input, true, true);
                    int width = reader.getWidth(0);
                    int height = reader.getHeight(0);
                    if (width < 1 || height < 1 || width > MAX_SIDE || height > MAX_SIDE
                            || (long) width * height > (long) MAX_SIDE * MAX_SIDE) throw badImage();
                    decoded = reader.read(0);
                } finally {
                    reader.dispose();
                }
            }
            if (decoded == null) throw badImage();
            BufferedImage rgb = new BufferedImage(decoded.getWidth(), decoded.getHeight(), BufferedImage.TYPE_INT_RGB);
            var graphics = rgb.createGraphics();
            graphics.setColor(java.awt.Color.WHITE);
            graphics.fillRect(0, 0, rgb.getWidth(), rgb.getHeight());
            graphics.drawImage(decoded, 0, 0, null);
            graphics.dispose();
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            if (!ImageIO.write(rgb, "jpeg", output) || output.size() == 0 || output.size() > MAX_UPLOAD_BYTES) throw badImage();
            return new ProcessedImage(output.toByteArray());
        } catch (IOException e) {
            throw badImage();
        }
    }

    @Transactional
    public void save(Long bookId, ProcessedImage image) {
        if (image != null) images.save(new BookImage(bookId, image.data()));
    }

    @Transactional(readOnly = true)
    public Set<Long> imageBookIds(List<Long> ids) {
        return ids.isEmpty() ? Set.of() : images.findBookIdsWithImages(ids).stream().collect(Collectors.toSet());
    }

    @Transactional(readOnly = true)
    public StoredImage visibleImage(long bookId) {
        if (books.findVisibleById(bookId).isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        BookImage image = images.findById(bookId).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        return new StoredImage(image.getContentType(), image.getData());
    }

    private static ResponseStatusException badImage() {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST,
                "Upload a valid JPEG or PNG image smaller than 2 MiB (maximum dimensions 4000 × 4000).");
    }
}
