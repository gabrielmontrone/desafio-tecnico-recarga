package br.com.gabrielmontrone.recarga.recargas;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;

// O banco lembra do que a fila esqueceu: retentativas, mensagens perdidas e recargas abandonadas numa queda (regra 5).
@Component
class Varredura {

    private final RecargaRepository repository;
    private final FilaRecargas fila;
    private final Clock clock;

    Varredura(RecargaRepository repository, FilaRecargas fila, Clock clock) {
        this.repository = repository;
        this.fila = fila;
        this.clock = clock;
    }

    // Só publica, quem trabalha é o consumidor. Publicar repetido não faz mal: a reserva barra o segundo.
    @Scheduled(fixedDelayString = "${varredura.intervalo}")
    void publicarVencidas() {
        repository.idsComAcaoVencida(clock.instant()).forEach(fila::publicar);
    }
}
