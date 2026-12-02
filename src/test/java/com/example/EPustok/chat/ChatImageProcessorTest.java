package com.example.EPustok.chat;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** Validation and re-encoding of uploaded photos, with no Spring context and no database. */
class ChatImageProcessorTest {
    private static final long LIMIT = 3L * 1024 * 1024;

    @Test
    void emptyFileIsRejected() {
        assertStatus(HttpStatus.BAD_REQUEST, () -> ChatImageProcessor.process(new byte[0], LIMIT));
        assertStatus(HttpStatus.BAD_REQUEST, () -> ChatImageProcessor.process(null, LIMIT));
    }

    @Test
    void fileOverTheLimitIsRejectedWithoutLookingAtTheContent() throws IOException {
        byte[] png = png(50, 50);
        ResponseStatusException e = assertStatus(HttpStatus.CONTENT_TOO_LARGE,
                () -> ChatImageProcessor.process(png, png.length - 1L));
        assertTrue(e.getReason().startsWith("Images must be "));
        // Garbage of exactly limit+1 bytes is refused as too large, not as the wrong type.
        assertStatus(HttpStatus.CONTENT_TOO_LARGE, () -> ChatImageProcessor.process(new byte[(int) LIMIT + 1], LIMIT));
    }

    @Test
    void unknownTypesAreRejected() {
        assertUnsupported("hello, this is a text file".getBytes(StandardCharsets.US_ASCII));
        assertUnsupported(new byte[] {'B', 'M', 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0});
        // RIFF is also the container of WAV files, so the WEBP marker is required.
        assertUnsupported("RIFF\u0010\0\0\0WAVEfmt ".getBytes(StandardCharsets.ISO_8859_1));
        assertUnsupported(new byte[] {'%', 'P', 'D', 'F', '-', '1', '.', '7', '\n', 0, 0, 0});
    }

    @Test
    void wrongMagicBytesAreRejectedWhenTheContentIsNotAnImage() {
        // The PNG signature followed by text: the type matches, the file does not.
        byte[] fakePng = concat(new byte[] {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'},
                "<script>alert(1)</script>".getBytes(StandardCharsets.US_ASCII));
        assertStatus(HttpStatus.UNSUPPORTED_MEDIA_TYPE, () -> ChatImageProcessor.process(fakePng, LIMIT));
        // A JPEG start followed by junk.
        byte[] fakeJpeg = concat(new byte[] {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF}, "not a jpeg".getBytes(StandardCharsets.US_ASCII));
        assertStatus(HttpStatus.UNSUPPORTED_MEDIA_TYPE, () -> ChatImageProcessor.process(fakeJpeg, LIMIT));
        // A GIF header with nothing decodable after it.
        assertStatus(HttpStatus.UNSUPPORTED_MEDIA_TYPE,
                () -> ChatImageProcessor.process("GIF89a-broken".getBytes(StandardCharsets.US_ASCII), LIMIT));
    }

    @Test
    void pngIsReencodedAndKeepsItsSize() throws IOException {
        byte[] original = png(30, 12);
        ChatImageProcessor.Processed photo = ChatImageProcessor.process(original, LIMIT);
        assertEquals("image/png", photo.contentType());
        BufferedImage decoded = ImageIO.read(new ByteArrayInputStream(photo.bytes()));
        assertEquals(30, decoded.getWidth());
        assertEquals(12, decoded.getHeight());
    }

    @Test
    void jpegExifOrientationIsAppliedAndTheMetadataIsDropped() throws IOException {
        byte[] withExif = withExifOrientation(jpeg(40, 20), 6);
        assertTrue(contains(withExif, "Exif"), "the test file carries EXIF");

        ChatImageProcessor.Processed photo = ChatImageProcessor.process(withExif, LIMIT);

        assertEquals("image/jpeg", photo.contentType());
        assertFalse(contains(photo.bytes(), "Exif"), "re-encoding must not copy EXIF");
        BufferedImage upright = ImageIO.read(new ByteArrayInputStream(photo.bytes()));
        assertEquals(20, upright.getWidth(), "orientation 6 turns a 40x20 landscape into 20x40");
        assertEquals(40, upright.getHeight());
    }

    @Test
    void jpegWithoutExifKeepsItsShape() throws IOException {
        ChatImageProcessor.Processed photo = ChatImageProcessor.process(jpeg(40, 20), LIMIT);
        BufferedImage decoded = ImageIO.read(new ByteArrayInputStream(photo.bytes()));
        assertEquals(40, decoded.getWidth());
        assertEquals(20, decoded.getHeight());
    }

    @Test
    void exifOrientationsFromOneToEightAreReadFromTheTag() throws IOException {
        for (int orientation = 1; orientation <= 8; orientation++) {
            assertEquals(orientation, ChatImageProcessor.exifOrientation(withExifOrientation(jpeg(4, 2), orientation)));
        }
        assertEquals(1, ChatImageProcessor.exifOrientation(jpeg(4, 2)));
    }

    @Test
    void sideLongerThanTheLimitIsRefusedFromTheHeader() throws IOException {
        assertStatus(HttpStatus.UNPROCESSABLE_CONTENT, () -> ChatImageProcessor.process(png(6001, 1), LIMIT));
    }

    @Test
    void totalPixelsAboveTheLimitAreRefused() throws IOException {
        // 4001 x 4001 is 16,008,001 pixels, one more than the limit of 16,000,000.
        assertStatus(HttpStatus.UNPROCESSABLE_CONTENT, () -> ChatImageProcessor.process(png(4001, 4001), LIMIT));
    }

    @Test
    void gifIsAcceptedAndStoredUnchanged() throws IOException {
        byte[] gif = gif(20, 20);
        ChatImageProcessor.Processed photo = ChatImageProcessor.process(gif, LIMIT);
        assertEquals("image/gif", photo.contentType());
        assertArrayEquals(gif, photo.bytes());
    }

    @Test
    void webpIsAcceptedAndItsMetadataChunksAreRemoved() {
        byte[] withMetadata = webp(true, 100, 50);
        assertTrue(contains(withMetadata, "EXIF") && contains(withMetadata, "XMP "));

        ChatImageProcessor.Processed photo = ChatImageProcessor.process(withMetadata, LIMIT);

        assertEquals("image/webp", photo.contentType());
        assertFalse(contains(photo.bytes(), "EXIF"));
        assertFalse(contains(photo.bytes(), "XMP "));
        assertTrue(contains(photo.bytes(), "VP8 "), "the picture data is kept");
        assertEquals("RIFF", new String(photo.bytes(), 0, 4, StandardCharsets.US_ASCII));
        assertEquals(photo.bytes().length - 8, littleEndian(photo.bytes(), 4), "RIFF size matches the new length");
        // The VP8X flags for EXIF (0x08) and XMP (0x04) are cleared with the chunks.
        int flags = photo.bytes()[20] & 0xFF;
        assertEquals(0, flags & 0x0C);
    }

    @Test
    void webpSimpleFormatIsAccepted() {
        ChatImageProcessor.Processed photo = ChatImageProcessor.process(webp(false, 64, 64), LIMIT);
        assertEquals("image/webp", photo.contentType());
    }

    @Test
    void webpDimensionsAboveTheSideLimitAreRefused() {
        assertStatus(HttpStatus.UNPROCESSABLE_CONTENT, () -> ChatImageProcessor.process(webp(false, 7000, 10), LIMIT));
    }

    @Test
    void malformedWebpIsRejected() {
        byte[] badStartCode = webp(false, 64, 64);
        badStartCode[23] = 0; // Corrupts the 9d 01 2a start code of the VP8 frame (payload at 20, tag 20-22).
        assertStatus(HttpStatus.UNSUPPORTED_MEDIA_TYPE, () -> ChatImageProcessor.process(badStartCode, LIMIT));
    }

    private static ResponseStatusException assertStatus(HttpStatus status, Executable action) {
        ResponseStatusException e = assertThrows(ResponseStatusException.class, action::run);
        assertEquals(status, e.getStatusCode(), e.getReason());
        return e;
    }

    private static void assertUnsupported(byte[] data) {
        assertStatus(HttpStatus.UNSUPPORTED_MEDIA_TYPE, () -> ChatImageProcessor.process(data, LIMIT));
    }

    @FunctionalInterface
    private interface Executable {
        void run() throws Exception;
    }

    private static byte[] png(int width, int height) throws IOException {
        return write(new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB), "png");
    }

    private static byte[] jpeg(int width, int height) throws IOException {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        for (int x = 0; x < width; x++) {
            for (int y = 0; y < height; y++) {
                image.setRGB(x, y, (x * 6) << 16 | (y * 12) << 8 | 0x40);
            }
        }
        return write(image, "jpeg");
    }

    private static byte[] gif(int width, int height) throws IOException {
        return write(new BufferedImage(width, height, BufferedImage.TYPE_BYTE_INDEXED), "gif");
    }

    private static byte[] write(BufferedImage image, String format) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        assertTrue(ImageIO.write(image, format, out), format);
        return out.toByteArray();
    }

    /** Inserts an APP1 segment with an Exif block right after the SOI marker. */
    private static byte[] withExifOrientation(byte[] jpeg, int orientation) {
        byte[] tiff = {
            'I', 'I', 42, 0, 8, 0, 0, 0, // Little-endian header, IFD0 at offset 8.
            1, 0, // One entry.
            0x12, 0x01, 3, 0, 1, 0, 0, 0, (byte) orientation, 0, 0, 0, // Orientation, SHORT, one value.
            0, 0, 0, 0 // No next IFD.
        };
        byte[] exif = concat("Exif\0\0".getBytes(StandardCharsets.US_ASCII), tiff);
        int length = exif.length + 2;
        byte[] segment = concat(new byte[] {(byte) 0xFF, (byte) 0xE1, (byte) (length >> 8), (byte) length}, exif);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(jpeg, 0, 2);
        out.writeBytes(segment);
        out.write(jpeg, 2, jpeg.length - 2);
        return out.toByteArray();
    }

    /**
     * A WebP file: a lossy frame of the given size, and optionally an extended (VP8X) header with EXIF and XMP chunks
     * that the processor must remove.
     */
    private static byte[] webp(boolean withMetadata, int width, int height) {
        byte[] frame = {
            0, 0, 0, // Frame tag: key frame.
            (byte) 0x9D, 0x01, 0x2A, // Start code.
            (byte) width, (byte) (width >> 8), (byte) height, (byte) (height >> 8)
        };
        ByteArrayOutputStream chunks = new ByteArrayOutputStream();
        if (withMetadata) {
            byte[] canvas = {
                0x0C, 0, 0, 0, // Flags: EXIF (0x08) and XMP (0x04) set.
                0, 0, 0, // Reserved.
                (byte) (width - 1), 0, 0, // Canvas width minus one, 24 bits.
                (byte) (height - 1), 0, 0 // Canvas height minus one, 24 bits.
            };
            chunk(chunks, "VP8X", canvas);
        }
        chunk(chunks, "VP8 ", frame);
        if (withMetadata) {
            chunk(chunks, "EXIF", new byte[] {1, 2, 3, 4, 5}); // Odd length: a pad byte follows.
            chunk(chunks, "XMP ", "<x:xmpmeta/>".getBytes(StandardCharsets.US_ASCII));
        }
        byte[] body = chunks.toByteArray();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes("RIFF".getBytes(StandardCharsets.US_ASCII));
        out.write(4 + body.length);
        out.write((4 + body.length) >> 8);
        out.write((4 + body.length) >> 16);
        out.write(0);
        out.writeBytes("WEBP".getBytes(StandardCharsets.US_ASCII));
        out.writeBytes(body);
        return out.toByteArray();
    }

    private static void chunk(ByteArrayOutputStream out, String fourcc, byte[] payload) {
        out.writeBytes(fourcc.getBytes(StandardCharsets.US_ASCII));
        out.write(payload.length);
        out.write(payload.length >> 8);
        out.write(payload.length >> 16);
        out.write(0);
        out.writeBytes(payload);
        if (payload.length % 2 == 1) {
            out.write(0);
        }
    }

    private static long littleEndian(byte[] b, int at) {
        return (b[at] & 0xFFL) | ((b[at + 1] & 0xFFL) << 8) | ((b[at + 2] & 0xFFL) << 16) | ((b[at + 3] & 0xFFL) << 24);
    }

    private static boolean contains(byte[] haystack, String needle) {
        return new String(haystack, StandardCharsets.ISO_8859_1).contains(needle);
    }

    private static byte[] concat(byte[] a, byte[] b) {
        byte[] out = new byte[a.length + b.length];
        System.arraycopy(a, 0, out, 0, a.length);
        System.arraycopy(b, 0, out, a.length, b.length);
        return out;
    }
}
