package br.com.catraca.identity;

import br.com.catraca.domain.Role;

/** Conta criada pela seed. */
public record SeedAccount(String name, String email, Role role) {
}
