package br.com.catraca.testsupport;

import br.com.catraca.shared.DateTimes;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Objects;

/** Relógio de teste. Congelado por padrão; injetado em todo lugar que pede Clock. */
public class AdjustableClock extends Clock {

    /** 2026-12-30T12:00:00-03:00 (= 2026-12-30T15:00:00Z). */
    public static final Instant DEFAULT_INSTANT = Instant.parse("2026-12-30T15:00:00Z");

    private volatile Instant frozen = DEFAULT_INSTANT;
    private volatile boolean systemTime;
    private volatile Duration systemOffset = Duration.ZERO;

    /** Volta a DEFAULT_INSTANT, congelado. Chamado antes de cada teste pela base. */
    public synchronized void reset() {
        setInstant(DEFAULT_INSTANT);
    }

    /** Congela no instante dado. */
    public synchronized void setInstant(Instant instant) {
        this.frozen = Objects.requireNonNull(instant, "instant");
        this.systemTime = false;
        this.systemOffset = Duration.ZERO;
    }

    /** Avança o instante congelado (ou desloca o relógio do sistema, se estiver em useSystemTime). */
    public synchronized void advance(Duration duration) {
        Objects.requireNonNull(duration, "duration");
        if (systemTime) {
            systemOffset = systemOffset.plus(duration);
        } else {
            frozen = frozen.plus(duration);
        }
    }

    /** Passa a seguir o relógio do sistema, até o próximo reset()/setInstant(). */
    public synchronized void useSystemTime() {
        this.systemTime = true;
        this.systemOffset = Duration.ZERO;
    }

    @Override
    public ZoneId getZone() {
        return DateTimes.ZONE;
    }

    @Override
    public Instant instant() {
        return systemTime ? Instant.now().plus(systemOffset) : frozen;
    }

    /** Visão no outro fuso que lê o mesmo instante (segue os ajustes deste relógio). */
    @Override
    public Clock withZone(ZoneId zone) {
        if (zone.equals(getZone())) {
            return this;
        }
        AdjustableClock source = this;
        return new Clock() {
            @Override
            public ZoneId getZone() {
                return zone;
            }

            @Override
            public Clock withZone(ZoneId other) {
                return source.withZone(other);
            }

            @Override
            public Instant instant() {
                return source.instant();
            }
        };
    }
}
