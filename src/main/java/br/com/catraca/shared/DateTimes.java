package br.com.catraca.shared;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

/** Datas do produto, sempre em America/Sao_Paulo. */
public final class DateTimes {

    public static final ZoneId ZONE = ZoneId.of("America/Sao_Paulo");

    private static final DateTimeFormatter DISPLAY = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm").withZone(ZONE);

    private DateTimes() {
    }

    /** "05/12/2030 21:00" (dd/MM/yyyy HH:mm, em ZONE). */
    public static String format(Instant instant) {
        return DISPLAY.format(instant);
    }

    /** Instant em ZONE com offset (ex.: 2030-12-05T21:00-03:00), para a API da F04. */
    public static OffsetDateTime toOffsetDateTime(Instant instant) {
        return instant.atZone(ZONE).toOffsetDateTime();
    }
}
