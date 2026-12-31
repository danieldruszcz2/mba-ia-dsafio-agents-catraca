package br.com.catraca.shared;

import java.security.SecureRandom;

/** Geração de ids de evento e ingresso e do código do ingresso (estáticos, SecureRandom). */
public final class Ids {

    public static final String EVENT_PREFIX = "evt_";
    public static final String TICKET_PREFIX = "tkt_";
    public static final String TICKET_CODE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    public static final int TICKET_CODE_LENGTH = 8;

    private static final String ID_ALPHABET = "abcdefghijklmnopqrstuvwxyz0123456789";
    private static final int ID_LENGTH = 8;
    private static final SecureRandom RANDOM = new SecureRandom();

    private Ids() {
    }

    /** "evt_" + 8 caracteres de [a-z0-9]. */
    public static String newEventId() {
        return EVENT_PREFIX + random(ID_ALPHABET, ID_LENGTH);
    }

    /** "tkt_" + 8 caracteres de [a-z0-9]. */
    public static String newTicketId() {
        return TICKET_PREFIX + random(ID_ALPHABET, ID_LENGTH);
    }

    /**
     * 8 caracteres de {@link #TICKET_CODE_ALPHABET}. Não garante unicidade: quem grava trata
     * a colisão (F03: checagem prévia + índice único).
     */
    public static String newTicketCode() {
        return random(TICKET_CODE_ALPHABET, TICKET_CODE_LENGTH);
    }

    private static String random(String alphabet, int length) {
        char[] chars = new char[length];
        for (int i = 0; i < length; i++) {
            chars[i] = alphabet.charAt(RANDOM.nextInt(alphabet.length()));
        }
        return new String(chars);
    }
}
