package br.com.catraca.events;

import java.math.BigInteger;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Conversão e validação dos campos de um evento (spec F02, seção 8): trim em tudo, no máximo uma
 * mensagem por campo (a da primeira regra que falhar), R01 contra o "agora" recebido.
 * R03 (lotação × vagas ocupadas) depende do banco sob lock e entra pelo EventService
 * ({@link Validated#rejectCapacityBelow(int)}).
 */
final class EventInput {

    static final int MAX_TEXT_LENGTH = 120;
    static final int MAX_CAPACITY = 1_000_000;

    static final String NAME_EMPTY = "Informe o nome do evento.";
    static final String NAME_TOO_LONG = "O nome deve ter no máximo 120 caracteres.";
    static final String STARTS_AT_EMPTY = "Informe a data e hora de início.";
    static final String STARTS_AT_INVALID = "Data e hora de início inválidas.";
    static final String STARTS_AT_NOT_FUTURE = "A data de início precisa estar no futuro.";
    static final String VENUE_EMPTY = "Informe o local do evento.";
    static final String VENUE_TOO_LONG = "O local deve ter no máximo 120 caracteres.";
    static final String CAPACITY_INVALID = "A lotação deve ser um número inteiro maior ou igual a 1.";
    static final String CAPACITY_TOO_LARGE = "A lotação deve ser no máximo 1.000.000.";

    /** Ordem dos campos no formulário e nas violações. */
    static final List<String> FIELDS = List.of("name", "startsAt", "venue", "capacity", "price");

    private static final Pattern INTEGER = Pattern.compile("^-?\\d+$");
    private static final BigInteger MAX_CAPACITY_BIG = BigInteger.valueOf(MAX_CAPACITY);

    /** datetime-local: yyyy-MM-dd'T'HH:mm, segundos opcionais. */
    private static final DateTimeFormatter LOCAL_INPUT =
            DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm[:ss]").withResolverStyle(ResolverStyle.STRICT);
    private static final DateTimeFormatter LOCAL_MINUTES = DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm");
    private static final DateTimeFormatter LOCAL_SECONDS = DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss");

    private EventInput() {
    }

    static String capacityBelowOccupied(int occupied) {
        return "A lotação não pode ficar menor que as vagas ocupadas (" + occupied + ").";
    }

    /** Formulário cru → valores e violações. */
    static Validated validate(EventForm form, Instant now) {
        Objects.requireNonNull(form, "form");
        Objects.requireNonNull(now, "now");
        Validated result = new Validated();
        result.name = text(form.getName(), "name", NAME_EMPTY, NAME_TOO_LONG, result);
        result.startsAt = startsAt(form.getStartsAt(), now, result);
        result.venue = text(form.getVenue(), "venue", VENUE_EMPTY, VENUE_TOO_LONG, result);
        result.capacity = capacity(form.getCapacity(), result);
        PriceInput.Parsed price = PriceInput.parse(form.getPrice());
        if (price.valid()) {
            result.priceCents = price.cents();
        } else {
            result.reject("price", price.error());
        }
        return result;
    }

    /** Entrada já tipada → as mesmas regras e mensagens. */
    static Validated validate(EventData data, Instant now) {
        Objects.requireNonNull(data, "data");
        Objects.requireNonNull(now, "now");
        Validated result = new Validated();
        result.name = text(data.name(), "name", NAME_EMPTY, NAME_TOO_LONG, result);
        if (data.startsAt() == null) {
            result.reject("startsAt", STARTS_AT_EMPTY);
        } else if (!data.startsAt().isAfter(now)) {
            result.reject("startsAt", STARTS_AT_NOT_FUTURE);
        } else {
            result.startsAt = data.startsAt();
        }
        result.venue = text(data.venue(), "venue", VENUE_EMPTY, VENUE_TOO_LONG, result);
        if (data.capacity() < 1) {
            result.reject("capacity", CAPACITY_INVALID);
        } else if (data.capacity() > MAX_CAPACITY) {
            result.reject("capacity", CAPACITY_TOO_LARGE);
        } else {
            result.capacity = data.capacity();
        }
        String priceError = PriceInput.check(data.priceCents());
        if (priceError == null) {
            result.priceCents = data.priceCents();
        } else {
            result.reject("price", priceError);
        }
        return result;
    }

    /** Instante → valor do datetime-local em America/Sao_Paulo ("2030-12-05T21:00"; segundos só se houver). */
    static String formatStartsAt(Instant instant) {
        LocalDateTime local = LocalDateTime.ofInstant(instant, EventService.ZONE);
        return (local.getSecond() == 0 && local.getNano() == 0 ? LOCAL_MINUTES : LOCAL_SECONDS).format(local);
    }

    private static String text(String raw, String field, String emptyMessage, String tooLongMessage,
                               Validated result) {
        String text = raw == null ? "" : raw.trim();
        if (text.isEmpty()) {
            result.reject(field, emptyMessage);
            return null;
        }
        if (text.codePointCount(0, text.length()) > MAX_TEXT_LENGTH) {
            result.reject(field, tooLongMessage);
            return null;
        }
        return text;
    }

    private static Instant startsAt(String raw, Instant now, Validated result) {
        String text = raw == null ? "" : raw.trim();
        if (text.isEmpty()) {
            result.reject("startsAt", STARTS_AT_EMPTY);
            return null;
        }
        Instant instant;
        try {
            instant = LocalDateTime.parse(text, LOCAL_INPUT).atZone(EventService.ZONE).toInstant();
        } catch (DateTimeParseException e) {
            result.reject("startsAt", STARTS_AT_INVALID);
            return null;
        }
        if (!instant.isAfter(now)) {
            result.reject("startsAt", STARTS_AT_NOT_FUTURE);
            return null;
        }
        return instant;
    }

    private static Integer capacity(String raw, Validated result) {
        String text = raw == null ? "" : raw.trim();
        if (!INTEGER.matcher(text).matches()) {
            result.reject("capacity", CAPACITY_INVALID);
            return null;
        }
        BigInteger value = new BigInteger(text);
        if (value.signum() <= 0) {
            result.reject("capacity", CAPACITY_INVALID);
            return null;
        }
        if (value.compareTo(MAX_CAPACITY_BIG) > 0) {
            result.reject("capacity", CAPACITY_TOO_LARGE);
            return null;
        }
        return value.intValueExact();
    }

    /** Resultado da validação: valores dos campos válidos e no máximo uma violação por campo. */
    static final class Validated {

        private final Map<String, String> errors = new LinkedHashMap<>();
        private String name;
        private Instant startsAt;
        private String venue;
        private Integer capacity;
        private Long priceCents;

        private Validated() {
        }

        /** Lotação convertida, ou null se o campo já tem violação. */
        Integer capacity() {
            return capacity;
        }

        /** R03: se a lotação é válida e menor que as ocupadas, vira violação do campo capacity. */
        Validated rejectCapacityBelow(int occupied) {
            if (capacity != null && capacity < occupied) {
                capacity = null;
                reject("capacity", capacityBelowOccupied(occupied));
            }
            return this;
        }

        boolean hasErrors() {
            return !errors.isEmpty();
        }

        /** Violações na ordem dos campos do formulário. */
        List<FieldViolation> violations() {
            List<FieldViolation> list = new ArrayList<>();
            for (String field : FIELDS) {
                String message = errors.get(field);
                if (message != null) {
                    list.add(new FieldViolation(field, message));
                }
            }
            return Collections.unmodifiableList(list);
        }

        /** Dados normalizados (trim); com violação → EventValidationException com todas elas. */
        EventData data() {
            if (hasErrors()) {
                throw new EventValidationException(violations());
            }
            return new EventData(name, startsAt, venue, capacity, priceCents);
        }

        private void reject(String field, String message) {
            errors.putIfAbsent(field, message);
        }
    }
}
