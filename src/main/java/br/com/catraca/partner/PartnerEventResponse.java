package br.com.catraca.partner;

import br.com.catraca.domain.Event;
import br.com.catraca.events.EventService;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.Objects;

/**
 * Item de GET /api/partner/events, com exatamente os campos do contrato fixo (PRD 6.1).
 * startsAt já formatado (D5): não depende da configuração global de datas do Jackson.
 */
public record PartnerEventResponse(String id, String name, String startsAt, long priceCents, int availableSeats) {

    /** ISO-8601 com offset, sem frações de segundo: 2027-01-15T21:00:00-03:00 ("xxx" nunca vira "Z"). */
    public static final DateTimeFormatter STARTS_AT = DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ssxxx");

    /** id, name e priceCents do evento; startsAt por formatStartsAt; availableSeats como recebido. */
    public static PartnerEventResponse of(Event event, int availableSeats) {
        Objects.requireNonNull(event, "event");
        return new PartnerEventResponse(event.getId(), event.getName(), formatStartsAt(event.getStartsAt()),
                event.getPriceCents(), availableSeats);
    }

    /** startsAt.atZone(EventService.ZONE).truncatedTo(ChronoUnit.SECONDS).format(STARTS_AT). */
    public static String formatStartsAt(Instant startsAt) {
        Objects.requireNonNull(startsAt, "startsAt");
        return startsAt.atZone(EventService.ZONE).truncatedTo(ChronoUnit.SECONDS).format(STARTS_AT);
    }
}
