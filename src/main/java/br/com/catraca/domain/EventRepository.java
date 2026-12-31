package br.com.catraca.domain;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

public interface EventRepository extends JpaRepository<Event, String> {

    /**
     * SELECT ... FOR UPDATE da linha do evento. Exige transação de escrita ativa
     * (MANDATORY: sem transação → IllegalTransactionStateException; numa transação readOnly
     * o PostgreSQL recusa o FOR UPDATE). Deve ser a PRIMEIRA carga do evento na transação:
     * se o evento já estiver no contexto de persistência, o Hibernate devolve a instância
     * antiga. O lock vale até o commit ou o rollback.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select e from Event e where e.id = :id")
    @Transactional(propagation = Propagation.MANDATORY)
    Optional<Event> findByIdForUpdate(@Param("id") String id);
}
