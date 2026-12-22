package br.com.gabrielmontrone.recarga.recargas;

import br.com.gabrielmontrone.recarga.TestcontainersConfiguration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.micrometer.metrics.test.autoconfigure.AutoConfigureMetrics;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
@AutoConfigureMetrics
class MetricasTest {

    @Autowired MockMvc mvc;
    @Autowired RecargaService service;
    @Autowired JdbcTemplate jdbc;

    @BeforeEach
    void limpar() {
        jdbc.update("DELETE FROM leitura");
        jdbc.update("DELETE FROM recarga");
    }

    @Test
    void contaAsPendenciasPorEtapa() throws Exception {
        var id = service.pedir("acme", "ACME-11").getId();
        service.mudar(id, (r, agora) -> r.pendenciar(EtapaPendente.INICIANDO, "teste", agora, agora));

        assertThat(metricas()).contains("recargas_pendentes{etapa=\"INICIANDO\"} 1.0")
                .contains("recargas_pendentes{etapa=\"ENCERRANDO\"} 0.0");
    }

    @Test
    void reciboSoContaComoAtrasadoDepoisDaTolerancia() throws Exception {
        concluirHa("ACME-12", 10);
        assertThat(metricas()).contains("recibos_atrasados 0.0");

        concluirHa("ACME-13", 61);
        assertThat(metricas()).contains("recibos_atrasados 1.0");

        jdbc.update("UPDATE recarga SET recibo_chave = 'acme/recibo.json'");
        assertThat(metricas()).contains("recibos_atrasados 0.0");
    }

    private void concluirHa(String conectorId, int segundos) {
        var id = service.pedir("acme", conectorId).getId();
        Instant quando = Instant.now().minusSeconds(segundos);
        service.mudar(id, Recarga::marcarCarregando);
        service.mudar(id, (r, agora) -> r.encerrar(quando));
        service.mudar(id, (r, agora) -> r.concluir(1000, 2000, quando));
    }

    // Sem token, como o Prometheus vai chamar.
    private String metricas() throws Exception {
        return mvc.perform(get("/actuator/prometheus")).andReturn().getResponse().getContentAsString();
    }
}
