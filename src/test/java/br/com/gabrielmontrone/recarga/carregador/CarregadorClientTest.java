package br.com.gabrielmontrone.recarga.carregador;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

// Sem Spring e sem Docker: um servidor HTTP falso faz o papel do carregador.
class CarregadorClientTest {

    private static final UUID NOSSA = UUID.randomUUID();
    private static final UUID OUTRA = UUID.randomUUID();

    interface Comportamento {
        void responder(HttpExchange http) throws IOException;
    }

    HttpServer servidor;
    CarregadorClient client;
    volatile Comportamento comportamento;
    final List<String> chamadas = new CopyOnWriteArrayList<>();

    @BeforeEach
    void ligarServidor() throws IOException {
        servidor = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        servidor.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        servidor.createContext("/", http -> {
            String corpo = new String(http.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            chamadas.add(http.getRequestMethod() + " " + http.getRequestURI() + " " + corpo);
            comportamento.responder(http);
        });
        servidor.start();
        // Folgado de propósito: na primeira chamada o Java ainda está aquecendo, e uma máquina lenta estouraria.
        client = new CarregadorClient("http://localhost:" + servidor.getAddress().getPort(),
                Duration.ofSeconds(3), Duration.ofSeconds(3));
    }

    @AfterEach
    void desligarServidor() {
        servidor.stop(0);
    }

    // ---------- iniciar ----------

    @Test
    void iniciarMandaORecargaIdNaRotaDoConector() {
        responde(200, "{\"situacao\": \"CARREGANDO\"}");

        assertThat(iniciar()).isEqualTo(ResultadoInicio.LIGADO);
        assertThat(chamadas).containsExactly("POST /conectores/ACME-01/iniciar {\"recargaId\":\"" + NOSSA + "\"}");
    }

    @Test
    void jaCarregandoComONossoIdContaComoLigado() {
        responde(409, "{\"erro\": \"JA_CARREGANDO\", \"recargaId\": \"" + NOSSA + "\"}");

        assertThat(iniciar()).isEqualTo(ResultadoInicio.LIGADO);
    }

    @Test
    void jaCarregandoComOutroIdEOcupado() {
        responde(409, "{\"erro\": \"JA_CARREGANDO\", \"recargaId\": \"" + OUTRA + "\"}");

        assertThat(iniciar()).isEqualTo(ResultadoInicio.OCUPADO);
    }

    @Test
    void recusaEIndisponibilidadeSaoDiferentes() {
        responde(422, "{\"erro\": \"COM_DEFEITO\"}");
        assertThat(iniciar()).isEqualTo(ResultadoInicio.COM_DEFEITO);

        responde(503, "{\"erro\": \"INDISPONIVEL\"}");
        assertThat(iniciar()).isEqualTo(ResultadoInicio.INDISPONIVEL);
    }

    // Se o cliente HTTP reenviasse o POST sozinho, seriam duas chamadas, e a queda passaria despercebida.
    @Test
    void conexaoDerrubadaESemCertezaComUmaChamadaSo() {
        comportamento = HttpExchange::close;

        assertThat(iniciar()).isEqualTo(ResultadoInicio.SEM_CERTEZA);
        assertThat(chamadas).hasSize(1);
    }

    @Test
    void respostaDemoradaESemCerteza() {
        comportamento = http -> {
            pausar(4000);
            enviar(http, 200, "{\"situacao\": \"CARREGANDO\"}");
        };

        assertThat(iniciar()).isEqualTo(ResultadoInicio.SEM_CERTEZA);
        assertThat(chamadas).hasSize(1);
    }

    @Test
    void carregadorForaDoArESemCerteza() {
        servidor.stop(0);

        assertThat(iniciar()).isEqualTo(ResultadoInicio.SEM_CERTEZA);
        assertThat(client.parar("ACME-01", NOSSA)).isFalse();
        assertThat(consultar()).isEqualTo(SituacaoConector.SEM_RESPOSTA);
    }

    @Test
    void oQueNaoReconhecemosESemCerteza() {
        responde(409, "{\"erro\": \"RECARGA_ENCERRADA\"}");
        assertThat(iniciar()).isEqualTo(ResultadoInicio.SEM_CERTEZA);

        responde(409, "{\"erro\": \"JA_CARREGANDO\", \"recargaId\": \"null\"}");
        assertThat(iniciar()).isEqualTo(ResultadoInicio.SEM_CERTEZA);

        responde(500, "isto não é json");
        assertThat(iniciar()).isEqualTo(ResultadoInicio.SEM_CERTEZA);
    }

    // ---------- parar ----------

    @Test
    void pararConfirmaQuandoDesligouAgoraOuJaEstavaDesligado() {
        responde(200, "{\"situacao\": \"LIVRE\"}");
        assertThat(client.parar("ACME-01", NOSSA)).isTrue();

        responde(409, "{\"erro\": \"NAO_ESTA_CARREGANDO\"}");
        assertThat(client.parar("ACME-01", NOSSA)).isTrue();

        assertThat(chamadas).first().asString().startsWith("POST /conectores/ACME-01/parar ");
    }

    @Test
    void pararSemRespostaNaoConfirma() {
        comportamento = HttpExchange::close;
        assertThat(client.parar("ACME-01", NOSSA)).isFalse();

        responde(503, "{\"erro\": \"INDISPONIVEL\"}");
        assertThat(client.parar("ACME-01", NOSSA)).isFalse();
    }

    // ---------- consultar ----------

    @Test
    void consultarDizDeQuemEARecarga() {
        responde(200, "{\"conectorId\": \"ACME-01\", \"situacao\": \"LIVRE\", \"recargaId\": null}");
        assertThat(consultar()).isEqualTo(SituacaoConector.LIVRE);

        responde(200, "{\"conectorId\": \"ACME-01\", \"situacao\": \"CARREGANDO\", \"recargaId\": \"" + NOSSA + "\"}");
        assertThat(consultar()).isEqualTo(SituacaoConector.NOSSA);

        responde(200, "{\"conectorId\": \"ACME-01\", \"situacao\": \"CARREGANDO\", \"recargaId\": \"" + OUTRA + "\"}");
        assertThat(consultar()).isEqualTo(SituacaoConector.DE_OUTRA);

        responde(500, "{}");
        assertThat(consultar()).isEqualTo(SituacaoConector.SEM_RESPOSTA);
    }

    // ---------- Apoio ----------

    private ResultadoInicio iniciar() {
        return client.iniciar("ACME-01", NOSSA);
    }

    private SituacaoConector consultar() {
        return client.consultar("ACME-01", NOSSA);
    }

    private void responde(int status, String corpo) {
        comportamento = http -> enviar(http, status, corpo);
    }

    private static void enviar(HttpExchange http, int status, String corpo) throws IOException {
        byte[] bytes = corpo.getBytes(StandardCharsets.UTF_8);
        http.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        http.sendResponseHeaders(status, bytes.length);
        http.getResponseBody().write(bytes);
        http.close();
    }

    private static void pausar(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
