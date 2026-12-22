package br.com.gabrielmontrone.recarga.recargas;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

import java.util.UUID;

@Component
class FilaRecargas {

    static final String NOME = "recargas";

    private static final Logger log = LoggerFactory.getLogger(FilaRecargas.class);

    private final RabbitTemplate rabbit;

    FilaRecargas(RabbitTemplate rabbit) {
        this.rabbit = rabbit;
    }

    // Só depois do commit: antes disso, o consumidor poderia procurar uma recarga que ainda não está no banco.
    @TransactionalEventListener
    void aoMudar(RecargaMudou evento) {
        publicar(evento.recargaId());
    }

    // A mensagem é só um aviso. Se ela se perder, a varredura encontra a recarga no banco.
    void publicar(UUID recargaId) {
        try {
            rabbit.convertAndSend(NOME, recargaId.toString());
            log.info("Recarga {} publicada na fila", recargaId);
        } catch (AmqpException e) {
            log.warn("Recarga {} não foi para a fila: {}", recargaId, e.getMessage());
        }
    }

    @Configuration
    static class Declaracao {

        // Durável: a fila continua existindo se o RabbitMQ reiniciar.
        @Bean
        Queue filaDeRecargas() {
            return new Queue(NOME, true);
        }
    }
}
