package br.com.gabrielmontrone.recarga.carregador;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.UUID;

// Fala com o carregador e traduz a resposta. Não muda a recarga e não tenta de novo: quem decide é quem chama.
// NEVER: dá erro se houver transação aberta. Esperar 5 s com a recarga travada atrasaria o /leituras.
@Component
@Transactional(propagation = Propagation.NEVER)
public class CarregadorClient {

    record Comando(UUID recargaId) { }

    // Serve para todas as respostas: o campo que não veio fica null.
    record Resposta(String situacao, String erro, String recargaId) { }

    private static final Logger log = LoggerFactory.getLogger(CarregadorClient.class);

    private final RestClient http;

    CarregadorClient(@Value("${carregador.url}") String url,
                     @Value("${carregador.timeout-conexao}") Duration timeoutConexao,
                     @Value("${carregador.timeout-resposta}") Duration timeoutResposta) {
        // HttpClient fixado aqui, e não o que o Spring escolher: ele não reenvia o POST quando a conexão cai.
        // Um reenvio automático esconderia a queda dos conectores 02 e 03.
        HttpClient cliente = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(timeoutConexao)
                .build();
        var fabrica = new JdkClientHttpRequestFactory(cliente);
        fabrica.setReadTimeout(timeoutResposta);
        this.http = RestClient.builder().baseUrl(url).requestFactory(fabrica).build();
    }

    public ResultadoInicio iniciar(String conectorId, UUID recargaId) {
        ResultadoInicio resultado = comandar("iniciar", conectorId, recargaId, ResultadoInicio.SEM_CERTEZA,
                (status, resposta) -> switch (status) {
                    case 200 -> ResultadoInicio.LIGADO;
                    case 409 -> traduzirConflito(resposta, recargaId);
                    case 422 -> ResultadoInicio.COM_DEFEITO;
                    case 503 -> ResultadoInicio.INDISPONIVEL;
                    default -> ResultadoInicio.SEM_CERTEZA;
                });
        log.info("Conector {}: iniciar a recarga {} -> {}", conectorId, recargaId, resultado);
        return resultado;
    }

    // true: com certeza o conector não está ligado para esta recarga. false: não sabemos, tentar de novo.
    public boolean parar(String conectorId, UUID recargaId) {
        // O 409 também confirma: um /parar anterior pode ter funcionado e só a resposta ter se perdido.
        boolean desligado = comandar("parar", conectorId, recargaId, false,
                (status, resposta) -> status == 200
                        || status == 409 && "NAO_ESTA_CARREGANDO".equals(resposta.erro()));
        log.info("Conector {}: parar a recarga {} -> {}", conectorId, recargaId, desligado ? "DESLIGADO" : "SEM_CERTEZA");
        return desligado;
    }

    public SituacaoConector consultar(String conectorId, UUID recargaId) {
        SituacaoConector situacao = executar("consultar", conectorId, http.get().uri("/conectores/{id}", conectorId),
                SituacaoConector.SEM_RESPOSTA,
                (status, resposta) -> {
                    if (status != 200) {
                        return SituacaoConector.SEM_RESPOSTA;
                    }
                    if ("LIVRE".equals(resposta.situacao())) {
                        return SituacaoConector.LIVRE;
                    }
                    if (!"CARREGANDO".equals(resposta.situacao()) || resposta.recargaId() == null) {
                        return SituacaoConector.SEM_RESPOSTA;
                    }
                    return ehNossa(resposta, recargaId) ? SituacaoConector.NOSSA : SituacaoConector.DE_OUTRA;
                });
        log.info("Conector {}: consultar para a recarga {} -> {}", conectorId, recargaId, situacao);
        return situacao;
    }

    // ---------- Auxiliares ----------

    private interface Traducao<T> {
        T traduzir(int status, Resposta resposta);
    }

    private ResultadoInicio traduzirConflito(Resposta resposta, UUID recargaId) {
        if (!"JA_CARREGANDO".equals(resposta.erro()) || !ehUuid(resposta.recargaId())) {
            return ResultadoInicio.SEM_CERTEZA;
        }
        // Já carregando com o nosso id: uma chamada anterior ligou, e a resposta dela se perdeu (conector 02).
        return ehNossa(resposta, recargaId) ? ResultadoInicio.LIGADO : ResultadoInicio.OCUPADO;
    }

    private static boolean ehNossa(Resposta resposta, UUID recargaId) {
        return recargaId.toString().equalsIgnoreCase(resposta.recargaId());
    }

    // Se o conector for liberado no meio do pedido, o 409 vem com o texto "null" no lugar do id.
    private static boolean ehUuid(String texto) {
        try {
            return texto != null && UUID.fromString(texto) != null;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private <T> T comandar(String comando, String conectorId, UUID recargaId, T naDuvida, Traducao<T> traducao) {
        return executar(comando, conectorId,
                http.post().uri("/conectores/{id}/{comando}", conectorId, comando)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(new Comando(recargaId)),
                naDuvida, traducao);
    }

    // Queda, timeout e corpo ilegível são esperados aqui: viram a resposta de dúvida, não uma exceção.
    private <T> T executar(String comando, String conectorId, RestClient.RequestHeadersSpec<?> requisicao,
                           T naDuvida, Traducao<T> traducao) {
        try {
            return requisicao.exchange((req, res) -> {
                Resposta resposta = res.bodyTo(Resposta.class);
                return traducao.traduzir(res.getStatusCode().value(),
                        resposta == null ? new Resposta(null, null, null) : resposta);
            });
        } catch (RestClientException e) {
            log.warn("Conector {}: {} ficou sem resposta válida: {}", conectorId, comando, e.getMessage());
            return naDuvida;
        }
    }
}
