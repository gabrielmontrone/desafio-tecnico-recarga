package br.com.gabrielmontrone.recarga.leituras;

import br.com.gabrielmontrone.recarga.leituras.LeituraController.LeituraRecebida;
import br.com.gabrielmontrone.recarga.recargas.Recarga;
import br.com.gabrielmontrone.recarga.recargas.RecargaService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

@Service
public class LeituraService {

    // O que o medidor marcava ao ligar e ao desligar.
    public record Medicao(long inicialWh, long finalWh) { }

    private static final Logger log = LoggerFactory.getLogger(LeituraService.class);

    private final LeituraRepository repository;
    private final RecargaService recargas;
    private final Clock clock;

    LeituraService(LeituraRepository repository, RecargaService recargas, Clock clock) {
        this.repository = repository;
        this.recargas = recargas;
        this.clock = clock;
    }

    // Nunca lança erro por leitura recusada: sem 2xx, o carregador insistiria por 2 minutos.
    @Transactional
    void receber(LeituraRecebida nova) {
        // A trava vem antes de qualquer outra consulta: as leituras da mesma recarga entram em fila,
        // e a repetida simultânea já enxerga a que foi gravada.
        Recarga recarga = recargas.travar(nova.recargaId()).orElse(null);
        if (recarga == null) {
            recusar(nova, "recarga inexistente");
            return;
        }

        // Repetida (regra 2): já está gravada, então só confirma. Vem antes das recusas, para não ir ao log como conflito.
        if (repository.existsById(nova.leituraId())) {
            return;
        }

        if (repository.existeConflito(nova.recargaId(), nova.sequencia(), nova.medidorWh())) {
            recusar(nova, "sequência ou medidor em conflito com outra leitura");
            return;
        }

        if (nova.ultima() && repository.existsByRecargaIdAndUltimaTrue(nova.recargaId())) {
            recusar(nova, "a recarga já tem a última leitura");
            return;
        }

        Instant agora = clock.instant();

        if (!recarga.receberLeitura(nova.conectorId(), nova.sequencia(), nova.ultima(), agora)) {
            recusar(nova, "conector de outra recarga, ou última sem pedido de encerramento");
            return;
        }
        
        // Pode ser só uma leitura atrasada, ou um conector ligado sem recarga ativa (regra 3).
        if (recarga.falhou()) {
            log.warn("Leitura {} chegou para a recarga {}, que já falhou", nova.leituraId(), nova.recargaId());
        }

        repository.save(new Leitura(nova.leituraId(), nova.recargaId(), nova.sequencia(), nova.medidorWh(),
                nova.ultima(), nova.medidoEm(), agora));
    }

    // Vazio enquanto faltar a sequência 0 ou a última. A ordem de chegada não importa (regra 2).
    @Transactional(readOnly = true)
    public Optional<Medicao> medicao(UUID recargaId) {
        return repository.findByRecargaIdAndSequencia(recargaId, 0)
                .flatMap(primeira -> repository.findByRecargaIdAndUltimaTrue(recargaId)
                        .map(ultima -> new Medicao(primeira.getMedidorWh(), ultima.getMedidorWh())));
    }

    // Sem o conectorId no log: a rota é aberta, e ele é texto livre de quem chamou.
    private void recusar(LeituraRecebida nova, String motivo) {
        log.warn("Leitura {} (sequência {}) da recarga {} recusada: {}",
                nova.leituraId(), nova.sequencia(), nova.recargaId(), motivo);
    }
}
