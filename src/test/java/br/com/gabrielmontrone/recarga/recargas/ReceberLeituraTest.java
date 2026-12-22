package br.com.gabrielmontrone.recarga.recargas;

import br.com.gabrielmontrone.recarga.TestcontainersConfiguration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

// Fica no pacote recargas para poder levar a recarga a ENCERRANDO, que é package-private.
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
class ReceberLeituraTest {

    private static final String CONECTOR = "ACME-08";

    @Autowired MockMvc mvc;
    @Autowired RecargaService service;
    @Autowired RecargaRepository repository;
    @Autowired TransactionTemplate transacao;
    @Autowired JdbcTemplate jdbc;

    UUID recargaId;

    // Limpa as tabelas e cria uma recarga.
    @BeforeEach
    void novaRecarga() {
        jdbc.update("DELETE FROM leitura");
        jdbc.update("DELETE FROM recarga");
        recargaId = service.pedir("acme", CONECTOR).getId();
    }

    @Test
    void repetidasSimultaneasRespondem2xxEGravamUmaSo() throws Exception {
        UUID leituraId = UUID.randomUUID();
        CountDownLatch largada = new CountDownLatch(1);
        List<Future<Integer>> envios = new ArrayList<>();

        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < 20; i++) {
                envios.add(executor.submit(() -> {
                    largada.await();
                    return enviar(leituraId, recargaId, CONECTOR, 0, 1000, false);
                }));
            }
            largada.countDown();
        }

        for (Future<Integer> envio : envios) {
            assertThat(envio.get()).isEqualTo(204);
        }
        assertThat(leiturasGravadas()).isEqualTo(1);
    }

    @Test
    void primeiraLeituraProvaQueOConectorLigou() throws Exception {
        assertThat(enviar(1, 1100, false)).isEqualTo(204);

        assertThat(status()).isEqualTo("CARREGANDO");
    }

    @Test
    void leituraAtrasadaNaoTiraARecargaDeEncerrando() throws Exception {
        encerrar();

        enviar(3, 1300, false);

        assertThat(status()).isEqualTo("ENCERRANDO");
        assertThat(proximoPassoVencido()).isFalse();
        assertThat(leiturasGravadas()).isEqualTo(1);
    }

    @Test
    void ultimaAdiantaOProximoPasso() throws Exception {
        encerrar();

        enviar(5, 1500, true);

        assertThat(proximoPassoVencido()).isTrue();
    }

    @Test
    void sequenciaZeroDepoisDaUltimaTambemAdiantaOProximoPasso() throws Exception {
        encerrar();
        enviar(5, 1500, true);
        adiarProximoPasso();

        enviar(0, 1000, false);

        assertThat(proximoPassoVencido()).isTrue();
    }

    @Test
    void leituraDeRecargaInexistenteRecebe2xxENaoGrava() throws Exception {
        assertThat(enviar(UUID.randomUUID(), UUID.randomUUID(), CONECTOR, 0, 1000, false)).isEqualTo(204);

        assertThat(leiturasGravadas()).isZero();
    }

    @Test
    void leituraDeOutroConectorNaoMudaARecarga() throws Exception {
        assertThat(enviar(UUID.randomUUID(), recargaId, "ACME-09", 0, 1000, false)).isEqualTo(204);

        assertThat(leiturasGravadas()).isZero();
        assertThat(status()).isEqualTo("INICIANDO");
    }

    @Test
    void ultimaSemPedidoDeEncerramentoERecusada() throws Exception {
        enviar(0, 1000, false);

        assertThat(enviar(1, 1100, true)).isEqualTo(204);

        assertThat(leiturasGravadas()).isEqualTo(1);
        assertThat(status()).isEqualTo("CARREGANDO");
    }

    @Test
    void segundaUltimaERecusada() throws Exception {
        encerrar();
        enviar(5, 1500, true);

        assertThat(enviar(6, 1600, true)).isEqualTo(204);

        assertThat(leiturasGravadas()).isEqualTo(1);
    }

    @Test
    void medidorQueDesceOuSequenciaRepetidaERecusado() throws Exception {
        enviar(2, 1200, false);

        assertThat(enviar(3, 1100, false)).isEqualTo(204); // depois, com medidor menor
        assertThat(enviar(1, 1300, false)).isEqualTo(204); // antes, com medidor maior
        assertThat(enviar(2, 1200, false)).isEqualTo(204); // mesma sequência, outro leituraId
        assertThat(leiturasGravadas()).isEqualTo(1);

        enviar(1, 1100, false); // atrasada, mas coerente
        assertThat(leiturasGravadas()).isEqualTo(2);
    }

    @Test
    void campoAusenteRecebe400() throws Exception {
        int resposta = mvc.perform(post("/leituras").contentType(MediaType.APPLICATION_JSON).content("""
                {"leituraId": "%s", "recargaId": "%s", "conectorId": "ACME-08", "sequencia": 0,
                 "medidorWh": 1000, "medidoEm": "2026-12-15T10:20:30-03:00"}
                """.formatted(UUID.randomUUID(), recargaId))).andReturn().getResponse().getStatus();

        assertThat(resposta).isEqualTo(400);
    }

    // ---------- Apoio ----------

    private int enviar(int sequencia, long medidorWh, boolean ultima) throws Exception {
        return enviar(UUID.randomUUID(), recargaId, CONECTOR, sequencia, medidorWh, ultima);
    }

    private int enviar(UUID leituraId, UUID recarga, String conector, int sequencia, long medidorWh, boolean ultima)
            throws Exception {
        return mvc.perform(post("/leituras").contentType(MediaType.APPLICATION_JSON).content("""
                {"leituraId": "%s", "recargaId": "%s", "conectorId": "%s", "sequencia": %d,
                 "medidorWh": %d, "medidoEm": "2026-12-15T10:20:30-03:00", "ultima": %b}
                """.formatted(leituraId, recarga, conector, sequencia, medidorWh, ultima)))
                .andReturn().getResponse().getStatus();
    }

    // Deixa a recarga em ENCERRANDO, com o próximo passo só daqui a uma hora.
    private void encerrar() {
        transacao.executeWithoutResult(t -> {
            Recarga recarga = service.travar(recargaId).orElseThrow();
            assertThat(recarga.marcarCarregando(Instant.now())).isTrue();
            assertThat(recarga.encerrar(Instant.now())).isTrue();
        });
        adiarProximoPasso();
    }

    private void adiarProximoPasso() {
        jdbc.update("UPDATE recarga SET proxima_acao_em = UTC_TIMESTAMP(3) + INTERVAL 1 HOUR");
    }

    private boolean proximoPassoVencido() {
        return jdbc.queryForObject("SELECT proxima_acao_em <= UTC_TIMESTAMP(3) FROM recarga", Boolean.class);
    }

    private String status() {
        return repository.findById(recargaId).orElseThrow().getStatus().name();
    }

    private int leiturasGravadas() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM leitura", Integer.class);
    }
}
