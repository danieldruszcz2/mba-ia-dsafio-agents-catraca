package br.com.catraca.sales;

/**
 * Fonte do código do ingresso. A implementação padrão (SalesConfiguration) só delega ao gerador de
 * {@code shared.Ids}; a interface existe para o teste de colisão forçar um código repetido.
 * Não garante unicidade: o PurchaseService confere com existsByCode.
 */
@FunctionalInterface
public interface TicketCodeSource {

    /** Um código candidato de 8 caracteres. */
    String nextCode();
}
