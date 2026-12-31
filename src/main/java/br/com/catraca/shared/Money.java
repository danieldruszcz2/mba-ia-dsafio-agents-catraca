package br.com.catraca.shared;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Dinheiro em centavos ↔ texto "R$ 1.234,56", montado à mão com espaço comum (U+0020)
 * depois de "R$" (o pt-BR do Java usaria o espaço não separável).
 */
public final class Money {

    private static final String PREFIX = "R$ ";
    private static final Pattern FORMAT = Pattern.compile("^(?:R\\$ )?(\\d{1,3}(?:\\.\\d{3})*),(\\d{2})$");

    private Money() {
    }

    /**
     * Centavos → "R$ 1.234,56". 0 → "R$ 0,00"; 35000 → "R$ 350,00";
     * 123456789 → "R$ 1.234.567,89". Negativo → IllegalArgumentException.
     */
    public static String format(long cents) {
        if (cents < 0) {
            throw new IllegalArgumentException("Valor negativo: " + cents);
        }
        String reais = Long.toString(cents / 100);
        long centavos = cents % 100;
        StringBuilder grouped = new StringBuilder();
        int firstGroup = reais.length() % 3 == 0 ? 3 : reais.length() % 3;
        grouped.append(reais, 0, firstGroup);
        for (int i = firstGroup; i < reais.length(); i += 3) {
            grouped.append('.').append(reais, i, i + 3);
        }
        return PREFIX + grouped + ',' + (centavos < 10 ? "0" : "") + centavos;
    }

    /**
     * Inverso de {@link #format(long)}: "R$ 1.234,56" ou "1.234,56" → 123456.
     * Outro formato → IllegalArgumentException.
     */
    public static long parse(String text) {
        if (text == null) {
            throw new IllegalArgumentException("Valor ausente");
        }
        Matcher matcher = FORMAT.matcher(text);
        if (!matcher.matches()) {
            throw new IllegalArgumentException("Formato de dinheiro inválido: " + text);
        }
        String reais = matcher.group(1).replace(".", "");
        if (reais.length() > 1 && reais.startsWith("0")) {
            throw new IllegalArgumentException("Formato de dinheiro inválido: " + text);
        }
        try {
            return Math.addExact(Math.multiplyExact(Long.parseLong(reais), 100L), Long.parseLong(matcher.group(2)));
        } catch (ArithmeticException | NumberFormatException e) {
            throw new IllegalArgumentException("Valor fora do limite: " + text, e);
        }
    }
}
