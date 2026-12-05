package com.example.EPustok.time;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.DateTimeException;
import java.time.format.DateTimeFormatter;
import java.sql.Timestamp;
import java.util.Locale;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class DisplayTime {
    private static final DateTimeFormatter TIME_FORMATTER = DateTimeFormatter.ofPattern("HH:mm 'UTC'xxx", Locale.ROOT);
    private static final DateTimeFormatter DATE_TIME_FORMATTER =
            DateTimeFormatter.ofPattern("dd MMM uuuu, HH:mm 'UTC'xxx", Locale.ROOT);

    private final ZoneId zone;

    public DisplayTime(@Value("${app.time-zone:Asia/Dhaka}") String zone) {
        try {
            this.zone = ZoneId.of(zone == null || zone.isBlank() ? "Asia/Dhaka" : zone.trim());
        } catch (DateTimeException e) {
            throw new IllegalStateException("Invalid app.time-zone: " + zone, e);
        }
    }

    public String time(Instant instant) {
        return TIME_FORMATTER.withZone(zone).format(instant);
    }

    public String dateTime(Object value) {
        if (value == null) return "";
        Instant instant;
        if (value instanceof Instant v) instant = v;
        else if (value instanceof Timestamp v) instant = v.toInstant();
        else if (value instanceof OffsetDateTime v) instant = v.toInstant();
        else if (value instanceof LocalDateTime) {
            throw new IllegalArgumentException("A local date-time has no time zone");
        } else {
            throw new IllegalArgumentException("Unsupported date-time type: " + value.getClass().getName());
        }
        return DATE_TIME_FORMATTER.withZone(zone).format(instant);
    }
}
