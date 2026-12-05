package com.example.EPustok.time;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class DisplayTime {
    private static final DateTimeFormatter FORMATTER =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm XXX", Locale.ROOT);

    private final ZoneId zone;

    public DisplayTime(@Value("${app.time-zone:Asia/Dhaka}") String zone) {
        this.zone = ZoneId.of(zone);
    }

    public String time(Instant instant) {
        return FORMATTER.withZone(zone).format(instant);
    }
}
