package br.com.catraca.identity;

/** Resultado de uma execução da seed: contas criadas agora e contas que já existiam. */
public record SeedResult(int created, int existing) {
}
