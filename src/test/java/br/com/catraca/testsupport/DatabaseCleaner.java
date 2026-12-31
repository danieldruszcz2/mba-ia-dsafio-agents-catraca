package br.com.catraca.testsupport;

import org.springframework.jdbc.core.JdbcTemplate;

/** Esvazia as tabelas do domínio antes de cada teste de integração. */
public class DatabaseCleaner {

    private final JdbcTemplate jdbc;

    public DatabaseCleaner(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * TRUNCATE payment_jobs, tickets, events, users RESTART IDENTITY CASCADE.
     * TRUNCATE não dispara os triggers de UPDATE. Apaga também as contas da seed;
     * quem precisa delas usa TestUsers (organizerA(), organizerB(), participant()).
     */
    public void clean() {
        jdbc.execute("TRUNCATE payment_jobs, tickets, events, users RESTART IDENTITY CASCADE");
    }
}
