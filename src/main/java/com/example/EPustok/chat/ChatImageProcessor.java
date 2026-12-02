package com.example.EPustok.chat;

import java.awt.Graphics2D;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Iterator;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.ImageOutputStream;
import javax.imageio.stream.MemoryCacheImageInputStream;
import javax.imageio.stream.MemoryCacheImageOutputStream;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/**
 * Decides whether an uploaded file is a photo the chat may store, and returns the bytes to store.
 *
 * <ul>
 *   <li>The type comes from the magic bytes. The client's Content-Type and file name are never read.</li>
 *   <li>Dimensions are read from the file header before any pixel is decoded, so a huge canvas is refused cheaply.</li>
 *   <li>JPEG and PNG are decoded and written again. The new file carries no EXIF, GPS or text metadata. A JPEG's EXIF
 *       orientation is applied to the pixels first, so the photo still shows upright.</li>
 *   <li>WebP has no decoder in the JDK. Its header is validated and its EXIF and XMP chunks are removed.</li>
 *   <li>GIF is decoded once to check it, then stored unchanged so that animation survives.</li>
 * </ul>
 *
 * Image data is read from memory streams only, so nothing is written to the temporary directory.
 */
final class ChatImageProcessor {
    static final int MAX_SIDE = 6000;
    static final long MAX_PIXELS = 16_000_000L;
    private static final float JPEG_QUALITY = 0.85f;
    private static final byte[] PNG_SIGNATURE = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'};

    /** The type found from the magic bytes and the bytes to store. */
    record Processed(String contentType, byte[] bytes) {}

    private ChatImageProcessor() {}

    static Processed process(byte[] data, long maxBytes) {
        if (data == null || data.length == 0) {
            throw reject(HttpStatus.BAD_REQUEST, "Choose an image to send.");
        }
        if (data.length > maxBytes) {
            throw reject(HttpStatus.CONTENT_TOO_LARGE, "Images must be " + describe(maxBytes) + " or smaller.");
        }
        String type = detect(data);
        if (type == null) {
            throw unsupported();
        }
        byte[] stored = switch (type) {
            case "image/jpeg" -> reencode(decode(data, "jpeg"), true, data);
            case "image/png" -> reencode(decode(data, "png"), false, data);
            case "image/gif" -> {
                decode(data, "gif"); // Validated only: the first frame must decode and the size must be sane.
                yield data;
            }
            default -> webp(data);
        };
        if (stored.length > maxBytes) {
            throw reject(HttpStatus.CONTENT_TOO_LARGE,
                    "The image is still larger than " + describe(maxBytes) + " after processing. Use a smaller image.");
        }
        return new Processed(type, stored);
    }

    /** The type the magic bytes name, or null when they name none of the four allowed types. */
    static String detect(byte[] data) {
        if (data.length >= 3 && (data[0] & 0xFF) == 0xFF && (data[1] & 0xFF) == 0xD8 && (data[2] & 0xFF) == 0xFF) {
            return "image/jpeg";
        }
        if (data.length >= PNG_SIGNATURE.length && Arrays.equals(data, 0, PNG_SIGNATURE.length, PNG_SIGNATURE, 0,
                PNG_SIGNATURE.length)) {
            return "image/png";
        }
        if (startsWith(data, "GIF87a") || startsWith(data, "GIF89a")) {
            return "image/gif";
        }
        if (data.length >= 12 && startsWith(data, "RIFF") && ascii(data, 8, 4).equals("WEBP")) {
            return "image/webp";
        }
        return null;
    }

    private static BufferedImage decode(byte[] data, String format) {
        Iterator<ImageReader> readers = ImageIO.getImageReadersByFormatName(format);
        if (!readers.hasNext()) {
            throw unreadable();
        }
        ImageReader reader = readers.next();
        try (ImageInputStream input = new MemoryCacheImageInputStream(new ByteArrayInputStream(data))) {
            reader.setInput(input);
            checkDimensions(reader.getWidth(0), reader.getHeight(0));
            BufferedImage image = reader.read(0);
            if (image == null) {
                throw unreadable();
            }
            return image;
        } catch (ResponseStatusException refused) {
            throw refused; // The dimension check: its message is meant for the sender.
        } catch (IOException | RuntimeException e) {
            // The exception is not passed on: a decoder message can describe the file's internals.
            throw unreadable();
        } finally {
            reader.dispose();
        }
    }

    /** Writes a fresh copy of the picture. A JPEG first gets its EXIF orientation applied to the pixels. */
    private static byte[] reencode(BufferedImage image, boolean jpeg, byte[] original) {
        try {
            if (jpeg) {
                return encodeJpeg(orient(image, exifOrientation(original)));
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try (ImageOutputStream stream = new MemoryCacheImageOutputStream(out)) {
                if (!ImageIO.write(image, "png", stream)) {
                    throw unreadable();
                }
            }
            return out.toByteArray();
        } catch (IOException | RuntimeException e) {
            throw unreadable();
        }
    }

    private static byte[] encodeJpeg(BufferedImage rgb) throws IOException {
        Iterator<ImageWriter> writers = ImageIO.getImageWritersByFormatName("jpeg");
        if (!writers.hasNext()) {
            throw unreadable();
        }
        ImageWriter writer = writers.next();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ImageOutputStream stream = new MemoryCacheImageOutputStream(out)) {
            writer.setOutput(stream);
            ImageWriteParam param = writer.getDefaultWriteParam();
            param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            param.setCompressionQuality(JPEG_QUALITY);
            // No metadata argument: the writer adds only its own JFIF header, so EXIF and GPS are not copied.
            writer.write(null, new IIOImage(rgb, null, null), param);
        } finally {
            writer.dispose();
        }
        return out.toByteArray();
    }

    /** Returns an upright RGB copy. Orientations 5 to 8 swap width and height. Orientation 1 is a plain copy. */
    static BufferedImage orient(BufferedImage source, int orientation) {
        int w = source.getWidth();
        int h = source.getHeight();
        AffineTransform transform = switch (orientation) {
            case 2 -> new AffineTransform(-1, 0, 0, 1, w, 0);
            case 3 -> new AffineTransform(-1, 0, 0, -1, w, h);
            case 4 -> new AffineTransform(1, 0, 0, -1, 0, h);
            case 5 -> new AffineTransform(0, 1, 1, 0, 0, 0);
            case 6 -> new AffineTransform(0, 1, -1, 0, h, 0);
            case 7 -> new AffineTransform(0, -1, -1, 0, h, w);
            case 8 -> new AffineTransform(0, -1, 1, 0, 0, w);
            default -> new AffineTransform();
        };
        boolean swap = orientation >= 5 && orientation <= 8;
        BufferedImage out = new BufferedImage(swap ? h : w, swap ? w : h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = out.createGraphics();
        try {
            g.drawImage(source, transform, null);
        } finally {
            g.dispose();
        }
        return out;
    }

    /**
     * The EXIF orientation tag (1 to 8) from the APP1 segment of a JPEG, or 1 when there is none or it cannot be read.
     * Only the header segments before the image data are searched.
     */
    static int exifOrientation(byte[] jpeg) {
        int pos = 2; // After the SOI marker.
        while (pos + 4 <= jpeg.length) {
            if ((jpeg[pos] & 0xFF) != 0xFF) {
                return 1;
            }
            int marker = jpeg[pos + 1] & 0xFF;
            if (marker == 0xFF) { // Fill byte.
                pos++;
                continue;
            }
            if (marker == 0xDA || marker == 0xD9) { // Start of scan or end of image: no more headers.
                return 1;
            }
            if (marker == 0x01 || (marker >= 0xD0 && marker <= 0xD7)) { // Standalone markers have no length.
                pos += 2;
                continue;
            }
            int length = u16be(jpeg, pos + 2);
            if (length < 2 || pos + 2 + length > jpeg.length) {
                return 1;
            }
            if (marker == 0xE1 && length >= 8 && startsWith(jpeg, pos + 4, "Exif\0\0")) {
                return tiffOrientation(jpeg, pos + 10, pos + 2 + length);
            }
            pos += 2 + length;
        }
        return 1;
    }

    private static int tiffOrientation(byte[] buf, int start, int end) {
        if (end - start < 8) {
            return 1;
        }
        boolean little;
        if (buf[start] == 'I' && buf[start + 1] == 'I') {
            little = true;
        } else if (buf[start] == 'M' && buf[start + 1] == 'M') {
            little = false;
        } else {
            return 1;
        }
        long ifd = start + u32(buf, start + 4, little);
        if (ifd + 2 > end) {
            return 1;
        }
        int count = u16(buf, (int) ifd, little);
        for (int i = 0; i < count; i++) {
            long entry = ifd + 2 + 12L * i;
            if (entry + 12 > end) {
                break;
            }
            int e = (int) entry;
            if (u16(buf, e, little) == 0x0112 && u16(buf, e + 2, little) == 3) { // Orientation, SHORT.
                int value = u16(buf, e + 8, little);
                return value >= 1 && value <= 8 ? value : 1;
            }
        }
        return 1;
    }

    /**
     * Validates a WebP file and removes its EXIF and XMP chunks. The picture data is copied unchanged. The header of the
     * first image chunk gives the dimensions, which are checked like those of the other formats.
     */
    private static byte[] webp(byte[] data) {
        long riffEnd = 8L + u32(data, 4, true);
        if (riffEnd > data.length || riffEnd < 12) {
            throw unreadable();
        }
        ByteArrayOutputStream chunks = new ByteArrayOutputStream();
        int[] dims = null;
        int pos = 12;
        while (pos < riffEnd) {
            if (pos + 8 > riffEnd) {
                throw unreadable();
            }
            String fourcc = ascii(data, pos, 4);
            long size = u32(data, pos + 4, true);
            long start = pos + 8L;
            long end = start + size;
            if (end > riffEnd) {
                throw unreadable();
            }
            byte[] payload = Arrays.copyOfRange(data, (int) start, (int) end);
            if (fourcc.equals("VP8X")) {
                if (payload.length < 10) {
                    throw unreadable();
                }
                dims = new int[] {1 + u24(payload, 4), 1 + u24(payload, 7)};
                payload[0] &= (byte) ~(0x08 | 0x04); // Clear the EXIF and XMP flags along with the chunks.
            } else if (fourcc.equals("VP8 ") && dims == null) {
                dims = lossyDimensions(payload);
            } else if (fourcc.equals("VP8L") && dims == null) {
                dims = losslessDimensions(payload);
            }
            if (!fourcc.equals("EXIF") && !fourcc.equals("XMP ")) {
                writeChunk(chunks, fourcc, payload);
            }
            pos = (int) Math.min(Integer.MAX_VALUE, end + (size & 1));
        }
        if (dims == null) {
            throw unreadable();
        }
        checkDimensions(dims[0], dims[1]);
        byte[] body = chunks.toByteArray();
        ByteArrayOutputStream out = new ByteArrayOutputStream(body.length + 12);
        out.writeBytes("RIFF".getBytes(StandardCharsets.US_ASCII));
        writeU32(out, 4L + body.length);
        out.writeBytes("WEBP".getBytes(StandardCharsets.US_ASCII));
        out.writeBytes(body);
        return out.toByteArray();
    }

    private static int[] lossyDimensions(byte[] payload) {
        boolean keyFrame = payload.length >= 10 && (payload[0] & 0x01) == 0;
        boolean startCode = payload.length >= 10 && (payload[3] & 0xFF) == 0x9D && (payload[4] & 0xFF) == 0x01
                && (payload[5] & 0xFF) == 0x2A;
        if (!keyFrame || !startCode) {
            throw unreadable();
        }
        return new int[] {u16(payload, 6, true) & 0x3FFF, u16(payload, 8, true) & 0x3FFF};
    }

    private static int[] losslessDimensions(byte[] payload) {
        if (payload.length < 5 || (payload[0] & 0xFF) != 0x2F) {
            throw unreadable();
        }
        long bits = u32(payload, 1, true);
        return new int[] {(int) (bits & 0x3FFF) + 1, (int) ((bits >>> 14) & 0x3FFF) + 1};
    }

    private static void writeChunk(ByteArrayOutputStream out, String fourcc, byte[] payload) {
        out.writeBytes(fourcc.getBytes(StandardCharsets.US_ASCII));
        writeU32(out, payload.length);
        out.writeBytes(payload);
        if ((payload.length & 1) == 1) {
            out.write(0);
        }
    }

    static void checkDimensions(long width, long height) {
        if (width < 1 || height < 1 || width > MAX_SIDE || height > MAX_SIDE || width * height > MAX_PIXELS) {
            throw reject(HttpStatus.UNPROCESSABLE_CONTENT,
                    "The image dimensions are too large. Use at most " + MAX_SIDE + " pixels per side and "
                            + MAX_PIXELS / 1_000_000 + " megapixels in total.");
        }
    }

    private static String describe(long bytes) {
        return bytes % 1_048_576 == 0 ? (bytes / 1_048_576) + " MB" : bytes + " bytes";
    }

    private static ResponseStatusException reject(HttpStatus status, String message) {
        return new ResponseStatusException(status, message);
    }

    private static ResponseStatusException unsupported() {
        return reject(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "Only JPEG, PNG, WebP or GIF images can be shared.");
    }

    private static ResponseStatusException unreadable() {
        return reject(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "The file could not be read as a JPEG, PNG, WebP or GIF image.");
    }

    private static boolean startsWith(byte[] data, String prefix) {
        return startsWith(data, 0, prefix);
    }

    private static boolean startsWith(byte[] data, int offset, String prefix) {
        byte[] expected = prefix.getBytes(StandardCharsets.ISO_8859_1);
        return data.length >= offset + expected.length
                && Arrays.equals(data, offset, offset + expected.length, expected, 0, expected.length);
    }

    private static String ascii(byte[] data, int offset, int length) {
        return new String(data, offset, length, StandardCharsets.ISO_8859_1);
    }

    private static int u16be(byte[] b, int i) {
        return ((b[i] & 0xFF) << 8) | (b[i + 1] & 0xFF);
    }

    private static int u16(byte[] b, int i, boolean little) {
        return little ? (b[i] & 0xFF) | ((b[i + 1] & 0xFF) << 8) : u16be(b, i);
    }

    private static long u32(byte[] b, int i, boolean little) {
        long v = little
                ? (b[i] & 0xFFL) | ((b[i + 1] & 0xFFL) << 8) | ((b[i + 2] & 0xFFL) << 16) | ((b[i + 3] & 0xFFL) << 24)
                : (b[i + 3] & 0xFFL) | ((b[i + 2] & 0xFFL) << 8) | ((b[i + 1] & 0xFFL) << 16) | ((b[i] & 0xFFL) << 24);
        return v;
    }

    private static int u24(byte[] b, int i) {
        return (b[i] & 0xFF) | ((b[i + 1] & 0xFF) << 8) | ((b[i + 2] & 0xFF) << 16);
    }

    private static void writeU32(ByteArrayOutputStream out, long value) {
        out.write((int) (value & 0xFF));
        out.write((int) ((value >>> 8) & 0xFF));
        out.write((int) ((value >>> 16) & 0xFF));
        out.write((int) ((value >>> 24) & 0xFF));
    }
}
