package com.example.EPustok.time;

import java.sql.Timestamp;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * The one place that turns a stored instant into text for a person: always in the configured zone
 * ({@code app.timezone}, environment variable APP_TIMEZONE) and always with that zone's offset, for example
 * "28 Nov 2026, 17:05 UTC+06:00". Storage and JSON timestamps stay in UTC. The JVM's own zone plays no part.
 *
 * <p>Templates call it as {@code @displayTime}.
 */
@Component("displayTime")
public class DisplayTime {
    static final String DEFAULT_ZONE = "Asia/Dhaka";
    // The offset instead of a zone abbreviation: "BDT" already means the currency on these pages.
    private static final DateTimeFormatter DATE_TIME =
            DateTimeFormatter.ofPattern("dd MMM yyyy, HH:mm 'UTC'xxx", Locale.ENGLISH);
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm 'UTC'xxx", Locale.ENGLISH);

    private final ZoneId zone;

    public DisplayTime(@Value("${app.timezone:" + DEFAULT_ZONE + "}") String zone) {
        String id = zone == null || zone.isBlank() ? DEFAULT_ZONE : zone.trim();
        try {
            this.zone = ZoneId.of(id);
        } catch (DateTimeException e) {
            throw new IllegalStateException(
                    "app.timezone (APP_TIMEZONE) is not a known time zone: " + id + ". Use an id such as " + DEFAULT_ZONE, e);
        }
    }

    /** Date and time, for example "28 Nov 2026, 17:05 UTC+06:00". Empty for null. */
    public String dateTime(Object stored) {
        return format(DATE_TIME, stored);
    }

    /** Time of day only, for example "17:05 UTC+06:00". Empty for null. */
    public String time(Object stored) {
        return format(TIME, stored);
    }

    private String format(DateTimeFormatter formatter, Object stored) {
        return stored == null ? "" : formatter.format(instantOf(stored).atZone(zone));
    }

    /**
     * Accepts the types that name one instant: Instant (JPA), OffsetDateTime, and java.sql.Timestamp, which is what
     * JdbcTemplate returns for a TIMESTAMPTZ column. A LocalDateTime is refused: it does not say which instant it is.
     */
    private static Instant instantOf(Object stored) {
        if (stored instanceof Instant instant) {
            return instant;
        }
        if (stored instanceof Timestamp timestamp) {
            return timestamp.toInstant();
        }
        if (stored instanceof OffsetDateTime offset) {
            return offset.toInstant();
        }
        throw new IllegalArgumentException("Not a point in time: " + stored.getClass().getName());
    }
}
