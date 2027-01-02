package br.com.catraca.shared;

import java.time.Instant;
import org.springframework.stereotype.Component;

/** Formatadores para as views: ${@fmt.money(event.priceCents)}, ${@fmt.dateTime(event.startsAt)}. */
@Component("fmt")
public class ViewFormatters {

    public String money(long cents) {
        return Money.format(cents);
    }

    public String dateTime(Instant instant) {
        return DateTimes.format(instant);
    }
}
