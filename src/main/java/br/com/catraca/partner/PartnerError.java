package br.com.catraca.partner;

/** Corpo de todo erro da API de parceiros: {"error":"<código>"}. */
public record PartnerError(String error) {
}
