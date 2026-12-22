package br.com.gabrielmontrone.recarga.recargas;

import br.com.gabrielmontrone.recarga.carregador.CarregadorClient;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

import java.util.UUID;

// Faz o próximo passo da recarga. Não tem @Transactional: a chamada de rede fica entre duas transações curtas.
@Component
class ConsumidorRecargas {

    private final RecargaService service;
    private final CarregadorClient carregador;

    ConsumidorRecargas(RecargaService service, CarregadorClient carregador) {
        this.service = service;
        this.carregador = carregador;
    }

    @RabbitListener(queues = FilaRecargas.NOME)
    void aoReceber(String recargaId) {
        service.reservar(UUID.fromString(recargaId)).ifPresent(this::avancar);
    }

    private void avancar(Recarga recarga) {
        if (recarga.getStatus() == StatusRecarga.INICIANDO) {
            ligar(recarga);
        }
    }

    private void ligar(Recarga recarga) {
        UUID id = recarga.getId();
        switch (carregador.iniciar(recarga.getConectorId(), id)) {
            case LIGADO -> service.mudar(id, Recarga::marcarCarregando);
            case COM_DEFEITO -> service.mudar(id, (r, agora) -> r.falhar("Conector com defeito", agora));
            case OCUPADO -> service.mudar(id, (r, agora) -> r.falhar("Conector ocupado por outra recarga", agora));
            case INDISPONIVEL -> service.mudar(id, Recarga::naoLigou);
            case SEM_CERTEZA -> conferirSeLigou(recarga);
        }
    }

    // A resposta se perdeu. Só o conector sabe se ligou (conectores 02 e 03).
    private void conferirSeLigou(Recarga recarga) {
        UUID id = recarga.getId();
        switch (carregador.consultar(recarga.getConectorId(), id)) {
            case NOSSA -> service.mudar(id, Recarga::marcarCarregando);
            case LIVRE -> service.mudar(id, Recarga::naoLigou);
            case DE_OUTRA -> service.mudar(id, (r, agora) -> r.falhar("Conector ocupado por outra recarga", agora));
            case SEM_RESPOSTA -> service.mudar(id, Recarga::semNoticiaAoLigar);
        }
    }
}