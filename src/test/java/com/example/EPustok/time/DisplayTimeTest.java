package com.example.EPustok.time;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.TimeZone;
import org.junit.jupiter.api.Test;

class DisplayTimeTest {
    private static final Instant EVENING_UTC = Instant.parse("2026-01-15T20:30:00Z");

    @Test void dhakaTimeCrossesMidnightAndCarriesItsOffset() {
        DisplayTime dhaka = new DisplayTime("Asia/Dhaka");
        assertEquals("16 Jan 2026, 02:30 UTC+06:00", dhaka.dateTime(EVENING_UTC));
        assertEquals("02:30 UTC+06:00", dhaka.time(EVENING_UTC));
    }

    @Test void anotherZoneCanBeConfiguredAndItsOffsetFollowsTheSeason() {
        DisplayTime london = new DisplayTime(" Europe/London ");
        assertEquals("15 Jan 2026, 20:30 UTC+00:00", london.dateTime(EVENING_UTC));
        assertEquals("15 Jul 2026, 21:30 UTC+01:00", london.dateTime(Instant.parse("2026-07-15T20:30:00Z")));
        assertEquals("02:15 UTC+05:45", new DisplayTime("Asia/Kathmandu").time(EVENING_UTC));
    }

    @Test void everyAcceptedTypeNamesTheSameInstantWhateverTheJvmZoneIs() {
        DisplayTime dhaka = new DisplayTime("Asia/Dhaka");
        TimeZone before = TimeZone.getDefault();
        try {
            for (String jvm : new String[] {"UTC", "Asia/Dhaka", "America/New_York"}) {
                TimeZone.setDefault(TimeZone.getTimeZone(jvm));
                for (Object stored : new Object[] {EVENING_UTC, Timestamp.from(EVENING_UTC),
                        OffsetDateTime.parse("2026-01-15T15:30:00-05:00")}) {
                    assertEquals("16 Jan 2026, 02:30 UTC+06:00", dhaka.dateTime(stored), jvm + " " + stored.getClass());
                }
            }
        } finally {
            TimeZone.setDefault(before);
        }
    }

    @Test void blankMeansTheDefaultAndNothingIsShownForNoTime() {
        assertEquals("02:30 UTC+06:00", new DisplayTime("  ").time(EVENING_UTC));
        assertEquals("", new DisplayTime("UTC").dateTime(null));
    }

    @Test void anUnknownZoneStopsTheApplicationAndATimeWithoutAZoneIsRefused() {
        assertThrows(IllegalStateException.class, () -> new DisplayTime("Dhaka"));
        DisplayTime dhaka = new DisplayTime("Asia/Dhaka");
        assertThrows(IllegalArgumentException.class, () -> dhaka.dateTime(LocalDateTime.parse("2026-01-15T20:30:00")));
    }
}
