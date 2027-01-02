package br.com.catraca.events;

import br.com.catraca.domain.Event;
import java.util.Objects;

/**
 * Formulário cru de evento, como o navegador envia. JavaBean (getters e setters) por causa do th:field.
 * Campos: name, startsAt (datetime-local), venue, capacity (inteiro) e price (reais: 100 | 100,00 | 100.00).
 */
public class EventForm {

    private String name;
    private String startsAt;
    private String venue;
    private String capacity;
    private String price;

    public EventForm() {
    }

    public EventForm(String name, String startsAt, String venue, String capacity, String price) {
        this.name = name;
        this.startsAt = startsAt;
        this.venue = venue;
        this.capacity = capacity;
        this.price = price;
    }

    /** Pré-preenchimento da edição: startsAt em America/Sao_Paulo ("2030-12-05T21:00"), price "100,00". */
    public static EventForm of(Event event) {
        Objects.requireNonNull(event, "event");
        return new EventForm(event.getName(), EventInput.formatStartsAt(event.getStartsAt()), event.getVenue(),
                Integer.toString(event.getCapacity()), PriceInput.format(event.getPriceCents()));
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getStartsAt() {
        return startsAt;
    }

    public void setStartsAt(String startsAt) {
        this.startsAt = startsAt;
    }

    public String getVenue() {
        return venue;
    }

    public void setVenue(String venue) {
        this.venue = venue;
    }

    public String getCapacity() {
        return capacity;
    }

    public void setCapacity(String capacity) {
        this.capacity = capacity;
    }

    public String getPrice() {
        return price;
    }

    public void setPrice(String price) {
        this.price = price;
    }

    @Override
    public String toString() {
        return "EventForm[name=" + name + ", startsAt=" + startsAt + ", venue=" + venue + ", capacity=" + capacity
                + ", price=" + price + "]";
    }
}
