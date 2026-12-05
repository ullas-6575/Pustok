package com.example.EPustok.market;

import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;

@Controller
public class BookImageController {
    private final BookImageService images;

    public BookImageController(BookImageService images) { this.images = images; }

    @GetMapping("/catalog/books/{id}/image")
    public ResponseEntity<byte[]> image(@PathVariable long id) {
        BookImageService.StoredImage image = images.visibleImage(id);
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(image.contentType()))
                .cacheControl(CacheControl.noCache()).body(image.data());
    }
}
