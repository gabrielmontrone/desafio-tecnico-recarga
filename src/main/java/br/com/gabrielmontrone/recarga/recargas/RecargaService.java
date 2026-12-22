package br.com.gabrielmontrone.recarga.recargas;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.context.ApplicationEventPublisher;

import java.time.Clock;
import java.util.Optional;
import java.util.UUID;

@Service 
public class RecargaService {

    private final RecargaRepository repository;
    private final Clock clock;
    private final ApplicationEventPublisher eventos;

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

    // Única porta para outros pacotes. Sem filtro de rede: quem chama é o carregador, não o motorista.
    // MANDATORY: exige a transação de quem chama; numa transação própria, a trava se soltaria no retorno.
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<Recarga> travar(UUID id) {
        return repository.findWithLockById(id);
    }
}