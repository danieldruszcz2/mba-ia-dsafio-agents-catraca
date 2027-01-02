package br.com.catraca.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.postgresql.util.PSQLException;
import org.postgresql.util.ServerErrorMessage;

/** Apoio dos testes de esquema: erro do PostgreSQL (SQLSTATE e constraint) dentro de uma exceção. */
final class PgErrors {

    private PgErrors() {
    }

    static PSQLException psql(Throwable error) {
        Throwable current = error;
        while (current != null) {
            if (current instanceof PSQLException psql) {
                return psql;
            }
            current = current.getCause();
        }
        throw new AssertionError("sem PSQLException na cadeia de " + error, error);
    }

    /** Executa e confere que o PostgreSQL recusou com o SQLSTATE e a constraint dados; devolve a exceção. */
    static Throwable assertRejected(ThrowingCallable call, String sqlState, String constraint) {
        Throwable error = catchThrowable(call);
        assertThat(error).as("esperava recusa com %s", constraint).isNotNull();
        PSQLException psql = psql(error);
        ServerErrorMessage server = psql.getServerErrorMessage();
        assertThat(psql.getSQLState()).as("SQLSTATE de %s", constraint).isEqualTo(sqlState);
        assertThat(server).isNotNull();
        assertThat(server.getConstraint()).isEqualTo(constraint);
        return error;
    }

    static String message(Throwable error) {
        return psql(error).getServerErrorMessage().getMessage();
    }
}
