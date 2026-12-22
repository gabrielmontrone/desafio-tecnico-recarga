package br.com.gabrielmontrone.recarga.recargas;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;

// As duas perguntas de um incidente: alguém precisa agir agora? Algo concluído ficou para trás?
// Contam no banco a cada consulta, então continuam certas depois de reiniciar.
@Component
class Metricas {

    // O normal é o recibo subir em segundos. Passou disso, o S3 não está respondendo.
    private static final Duration TOLERANCIA_DO_RECIBO = Duration.ofMinutes(1);

    Metricas(MeterRegistry registro, RecargaRepository repository, Clock clock) {
        for (EtapaPendente etapa : EtapaPendente.values()) {
            Gauge.builder("recargas.pendentes", () -> repository.countByEtapaPendente(etapa))
                    .description("Recargas que não se resolveram sozinhas no prazo")
                    .tag("etapa", etapa.name())
                    .register(registro);
        }

        Gauge.builder("recibos.atrasados",
                        () -> repository.recibosAtrasados(clock.instant().minus(TOLERANCIA_DO_RECIBO)))
                .description("Recargas concluídas há mais de 1 minuto e ainda sem recibo no S3")
                .register(registro);
    }
}