package br.com.catraca.events.web;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/** Registro das seções da página de gestão. Recebe todos os beans ManagementSection. */
@Component
public class ManagementSections {

    private static final Pattern KEY = Pattern.compile("^[a-z0-9-]+$");

    private final List<ManagementSection> sections;

    /**
     * Valida na subida: key no formato [a-z0-9-]+, key única, template não vazio.
     * Violação → IllegalStateException e a aplicação não sobe (os gates falham).
     */
    public ManagementSections(List<ManagementSection> sections) {
        Objects.requireNonNull(sections, "sections");
        Set<String> keys = new HashSet<>();
        for (ManagementSection section : sections) {
            String key = section.key();
            if (key == null || !KEY.matcher(key).matches()) {
                throw new IllegalStateException("ManagementSection com key fora de [a-z0-9-]+: '" + key + "' ("
                        + section.getClass().getName() + ")");
            }
            if (!keys.add(key)) {
                throw new IllegalStateException("ManagementSection com key duplicada: '" + key + "' ("
                        + section.getClass().getName() + ")");
            }
            if (section.template() == null || section.template().isBlank()) {
                throw new IllegalStateException("ManagementSection '" + key + "' sem template");
            }
            if (section.fragment() == null || section.fragment().isBlank()) {
                throw new IllegalStateException("ManagementSection '" + key + "' sem fragmento");
            }
        }
        List<ManagementSection> sorted = new ArrayList<>(sections);
        sorted.sort(Comparator.comparingInt(ManagementSection::order).thenComparing(ManagementSection::key));
        this.sections = List.copyOf(sorted);
    }

    /** Seções com appliesTo == true, ordenadas por order() e key(), já com os dados de model(). */
    public List<RenderedSection> render(ManagementContext context) {
        Objects.requireNonNull(context, "context");
        List<RenderedSection> rendered = new ArrayList<>();
        for (ManagementSection section : sections) {
            if (section.appliesTo(context)) {
                Map<String, Object> data = section.model(context);
                Map<String, Object> copy = data == null
                        ? Map.of()
                        : Collections.unmodifiableMap(new LinkedHashMap<>(data));
                rendered.add(new RenderedSection(section.key(), section.template(), section.fragment(), copy));
            }
        }
        return Collections.unmodifiableList(rendered);
    }

    /** Keys registradas, na ordem da página (diagnóstico e testes). */
    public List<String> keys() {
        return sections.stream().map(ManagementSection::key).toList();
    }
}
