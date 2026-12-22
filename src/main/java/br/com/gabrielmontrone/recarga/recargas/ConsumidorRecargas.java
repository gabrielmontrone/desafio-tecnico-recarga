package br.com.gabrielmontrone.recarga.recargas;

import br.com.gabrielmontrone.recarga.carregador.CarregadorClient;
import br.com.gabrielmontrone.recarga.leituras.LeituraService;
import br.com.gabrielmontrone.recarga.recibos.ReciboClient;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.UUID;

// Faz o próximo passo da recarga. Não tem @Transactional: a chamada de rede fica entre duas transações curtas.
@Component
class ConsumidorRecargas {

    private final RecargaService service;
    private final CarregadorClient carregador;
    private final LeituraService leituras;
    private final ReciboClient recibos;

    ConsumidorRecargas(RecargaService service, CarregadorClient carregador, LeituraService leituras,
                       ReciboClient recibos) {
        this.service = service;
        this.carregador = carregador;
        this.leituras = leituras;
        this.recibos = recibos;
    }

    @RabbitListener(queues = FilaRecargas.NOME)
    void aoReceber(String recargaId) {
        service.reservar(UUID.fromString(recargaId)).ifPresent(this::avancar);
    }

    private void avancar(Recarga recarga) {
        switch (recarga.getStatus()) {
            case INICIANDO -> ligar(recarga);
            case ENCERRANDO -> desligar(recarga);
            case PENDENTE -> resolverPendencia(recarga);
            case CONCLUIDA -> guardarRecibo(recarga);
            case CARREGANDO, FALHOU -> { }
        }
    }

    private void resolverPendencia(Recarga recarga) {
        switch (recarga.getEtapaPendente()) {
            // Só pergunta, não liga: o motorista pediu há mais de um minuto e pode já ter ido embora.
            case INICIANDO -> conferirSeLigou(recarga);
            case ENCERRANDO, LEITURA_FINAL -> desligar(recarga);
        }
    }

    // ---------- Ligar ----------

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

    // ---------- Desligar ----------

    // Confirma o desligamento mesmo que a última leitura já tenha chegado: só fecha com certeza (regra 3).
    // Repetir o /parar não faz mal: se já desligou, o carregador responde que não está carregando.
    private void desligar(Recarga recarga) {
        UUID id = recarga.getId();
        if (carregador.parar(recarga.getConectorId(), id)) {
            service.mudar(id, this::fecharConta);
        } else {
            service.mudar(id, Recarga::semNoticiaAoDesligar);
        }
    }

    // Roda dentro da transação do mudar, com a recarga travada: a última leitura não chega entre a consulta e a gravação.
    private void fecharConta(Recarga recarga, Instant agora) {
        leituras.medicao(recarga.getId()).ifPresentOrElse(
                medicao -> recarga.concluir(medicao.inicialWh(), medicao.finalWh(), agora),
                () -> recarga.semLeituraFinal(agora));
    }

    // ---------- Recibo ----------

    private void guardarRecibo(Recarga recarga) {
        UUID id = recarga.getId();
        recibos.guardar(recarga.recibo()).ifPresentOrElse(
                chave -> service.mudar(id, (r, agora) -> r.reciboGuardado(chave)),
                () -> service.mudar(id, Recarga::reciboNaoGuardado));
    }
}
