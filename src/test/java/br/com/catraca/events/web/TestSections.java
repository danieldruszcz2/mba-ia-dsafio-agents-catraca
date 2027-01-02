package br.com.catraca.events.web;

import java.util.HashMap;
import java.util.Map;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Só de teste (src/test): duas seções da página de gestão, como uma feature consumidora faria.
 * Só aparecem em eventos cujo nome começa com {@link #EVENT_PREFIX}, para não mudar as páginas
 * dos outros testes.
 */
@Configuration(proxyBeanMethods = false)
public class TestSections {

    public static final String EVENT_PREFIX = "Secoes de teste";
    /** Flash lido pela seção A (prefixo da key, regra 3 da F02.P4). */
    public static final String FLASH_A = "testeAMensagem";
    /** Atributo posto por quem chama ManagementPage.render, lido pela seção B. */
    public static final String ATTRIBUTE_B = "testeBAtributo";

    @Bean
    ManagementSection testeASection() {
        return new PrefixedSection("teste-a", 200, "events-teste/secao-a", "secao") {
            @Override
            public Map<String, Object> model(ManagementContext context) {
                Map<String, Object> data = base(context);
                data.put("message", context.attributes().get(FLASH_A));
                return data;
            }
        };
    }

    @Bean
    ManagementSection testeBSection() {
        return new PrefixedSection("teste-b", 100, "events-teste/secao-b", "bloco") {
            @Override
            public Map<String, Object> model(ManagementContext context) {
                Map<String, Object> data = base(context);
                data.put("attribute", context.attributes().get(ATTRIBUTE_B));
                data.put("sawEventAttribute", context.attributes().get("event") instanceof ManagedEventView);
                return data;
            }
        };
    }

    private abstract static class PrefixedSection implements ManagementSection {

        private final String key;
        private final int order;
        private final String template;
        private final String fragment;

        PrefixedSection(String key, int order, String template, String fragment) {
            this.key = key;
            this.order = order;
            this.template = template;
            this.fragment = fragment;
        }

        @Override
        public String key() {
            return key;
        }

        @Override
        public int order() {
            return order;
        }

        @Override
        public String template() {
            return template;
        }

        @Override
        public String fragment() {
            return fragment;
        }

        @Override
        public boolean appliesTo(ManagementContext context) {
            return context.event().getName().startsWith(EVENT_PREFIX);
        }

        Map<String, Object> base(ManagementContext context) {
            Map<String, Object> data = new HashMap<>();
            data.put("eventId", context.event().getId());
            data.put("eventStatus", context.event().getStatus().name());
            data.put("organizerName", context.organizer().name());
            return data;
        }
    }
}
