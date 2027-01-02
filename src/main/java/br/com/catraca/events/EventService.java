package br.com.catraca.events;

import java.time.ZoneId;
import org.springframework.stereotype.Service;

/** Eventos do organizador: lista, criação, edição e publicação (R01, R02, R03). */
@Service
public class EventService {

    /** Fuso do produto (PRD 15). Usado para interpretar e exibir datas. Igual a shared.DateTimes.ZONE. */
    public static final ZoneId ZONE = ZoneId.of("America/Sao_Paulo");
}
