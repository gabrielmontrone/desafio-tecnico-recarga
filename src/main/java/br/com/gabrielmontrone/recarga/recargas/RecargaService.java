package br.com.gabrielmontrone.recarga.recargas;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;

import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BiConsumer;

@Service 
public class RecargaService {

    private final RecargaRepository repository;
    private final Clock clock;
    private final ApplicationEventPublisher eventos;

    private static final Logger log = LoggerFactory.getLogger(RecargaService.class);

    RecargaService(RecargaRepository repository, Clock clock, ApplicationEventPublisher eventos) {
        this.repository = repository;
        this.clock = clock;
        this.eventos = eventos;
    }

    @Transactional
    Recarga pedir (String tenantId, String conectorId) {
        // O tenant é uma rede conhecida e o conector é dela? Se não, 404.
        Rede rede = Rede.doTenant(tenantId)
                .filter(r -> r.temConector(conectorId))
                .orElseThrow(() -> new NaoEncontradoException("Conector não encontrado."));

        // Instancia a nova recarga.
        Recarga recarga = Recarga.nova(tenantId, conectorId, rede.tarifa(), clock.instant());

        // Não consulta antes: tenta gravar, e o índice único decide (regra 1).
        // Recusou pela trava: conector em uso (409). Qualquer outra recusa é bug nosso e segue como erro.
        try {
            Recarga gravada = repository.saveAndFlush(recarga);
            eventos.publishEvent(new RecargaMudou(gravada.getId()));
            return gravada;
        } 
        catch (DataIntegrityViolationException e) {
            if (e.getMostSpecificCause().getMessage().contains("uk_recarga_conector_ativo")) {
                throw new ConectorEmUsoException(conectorId);
            }
            throw e;
        }
    }

    // Recarga de outra rede é tratada como inexistente: 404 (regra 4).
    @Transactional(readOnly = true)
    Recarga buscar (String tenantId, UUID id) {
        return repository.findByIdAndTenantId(id, tenantId).orElseThrow(() -> 
                new NaoEncontradoException("Recarga não encontrada."));
    }

    // Só anota o pedido: quem desliga é o consumidor. Pedir de novo devolve o estado atual, sem efeito.
    @Transactional
    Recarga encerrar(String tenantId, UUID id) {
        Recarga recarga = repository.findWithLockByIdAndTenantId(id, tenantId).orElseThrow(() ->
                new NaoEncontradoException("Recarga não encontrada."));

        // Ainda ligando: um /parar agora poderia chegar ao carregador antes do /iniciar.
        if (recarga.estaLigando()) {
            throw new RecargaNaoIniciadaException();
        }
        if (recarga.encerrar(clock.instant())) {
            eventos.publishEvent(new RecargaMudou(id));
        }
        return recarga;
    }

    // Vazio quando não há nada a fazer agora, ou quando outro consumidor já está cuidando dela.
    @Transactional
    Optional<Recarga> reservar(UUID id) {
        return repository.findWithLockById(id).filter(recarga -> recarga.reservar(clock.instant()));
    }

    // Trava, muda e grava, numa transação curta. A recarga é lida de novo porque pode ter mudado 
    // enquanto o consumidor esperava o carregador.
    @Transactional
    void mudar(UUID id, BiConsumer<Recarga, Instant> mudanca) {
        Recarga recarga = repository.findWithLockById(id).orElseThrow();
        StatusRecarga antes = recarga.getStatus();
        mudanca.accept(recarga, clock.instant());
        log.info("Recarga {}: {} -> {}", id, antes, recarga.getStatus());
    }

    // Única porta para outros pacotes. Sem filtro de rede: quem chama é o carregador, não o motorista.
    // MANDATORY: exige a transação de quem chama; numa transação própria, a trava se soltaria no retorno.
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<Recarga> travar(UUID id) {
        return repository.findWithLockById(id);
    }
}