package br.com.catraca.events;

import java.math.BigDecimal;
import java.util.regex.Pattern;

/**
 * Preço do formulário em reais ↔ centavos. Aceita exatamente 100, 100,00 e 100.00 (até duas casas,
 * sem separador de milhar): 1.000,00 é rejeitado pelo formato. Limite: R$ 1.000.000,00 (decisão D4).
 */
final class PriceInput {

    static final Pattern FORMAT = Pattern.compile("^-?\\d+([.,]\\d{1,2})?$");
    static final long MAX_CENTS = 100_000_000L;

    static final String FORMAT_MESSAGE = "Informe o preço em reais, como 100, 100,00 ou 100.00.";
    static final String NOT_POSITIVE_MESSAGE = "O preço deve ser maior que zero.";
    static final String TOO_HIGH_MESSAGE = "O preço deve ser no máximo R$ 1.000.000,00.";

    private static final BigDecimal MAX = BigDecimal.valueOf(MAX_CENTS, 2);

    private PriceInput() {
    }

    /** Centavos, ou a mensagem da primeira regra que falhou (formato → maior que zero → máximo). */
    record Parsed(long cents, String error) {

        static Parsed ok(long cents) {
            return new Parsed(cents, null);
        }

        static Parsed failed(String error) {
            return new Parsed(0, error);
        }

        boolean valid() {
            return error == null;
        }
    }

    /** Texto do formulário (com trim) → centavos. "100" → 10000, "99,9" → 9990. */
    static Parsed parse(String raw) {
        String text = raw == null ? "" : raw.trim();
        if (text.isEmpty() || !FORMAT.matcher(text).matches()) {
            return Parsed.failed(FORMAT_MESSAGE);
        }
        BigDecimal reais = new BigDecimal(text.replace(',', '.'));
        if (reais.signum() <= 0) {
            return Parsed.failed(NOT_POSITIVE_MESSAGE);
        }
        if (reais.compareTo(MAX) > 0) {
            return Parsed.failed(TOO_HIGH_MESSAGE);
        }
        return Parsed.ok(reais.movePointRight(2).longValueExact());
    }

    /** Mesmas faixas para centavos já tipados; null quando válido. */
    static String check(long cents) {
        if (cents <= 0) {
            return NOT_POSITIVE_MESSAGE;
        }
        if (cents > MAX_CENTS) {
            return TOO_HIGH_MESSAGE;
        }
        return null;
    }

    /** Pré-preenchimento da edição, sem separador de milhar: 10000 → "100,00", 1234567 → "12345,67". */
    static String format(long cents) {
        if (cents < 0) {
            throw new IllegalArgumentException("Preço negativo: " + cents);
        }
        long centavos = cents % 100;
        return (cents / 100) + "," + (centavos < 10 ? "0" : "") + centavos;
    }
}
