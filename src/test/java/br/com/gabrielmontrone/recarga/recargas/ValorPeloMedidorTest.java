package br.com.gabrielmontrone.recarga.recargas;

import br.com.gabrielmontrone.recarga.TestcontainersConfiguration;
import br.com.gabrielmontrone.recarga.leituras.LeituraService;
import br.com.gabrielmontrone.recarga.leituras.LeituraService.Medicao;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
class ValorPeloMedidorTest {
    
    record Envio(UUID leituraId, int sequencia, long medidorWh, boolean ultima) { }

    @Autowired MockMvc mvc;
    @Autowired RecargaService service;
    @Autowired LeituraService leituras;
    @Autowired TransactionTemplate transacao;

    // Regra 2: leituras repetidas e fora de ordem, e o valor é o que o medidor registrou.
    // Se o cálculo usar a primeira ou a última leitura que chegou, ao invés da sequência, esse teste falha.

    @Test
    void valorNaoDependeDaOrdemNemDasRepetidas() throws Exception {
        UUID id = service.pedir("acme", "ACME-10").getId();

        Envio l0 = new Envio(UUID.randomUUID(), 0, 412_000, false);
        Envio l1 = new Envio(UUID.randomUUID(), 1, 412_600, false);
        Envio l2 = new Envio(UUID.randomUUID(), 2, 413_300, false);
        Envio l3 = new Envio(UUID.randomUUID(), 3, 413_900, false);
        Envio l4 = new Envio(UUID.randomUUID(), 4, 414_500, true);

        enviar(id, l1); // sequência 1 chega antes da 0
        enviar(id, l0);
        enviar(id, l0); // repetida
        enviar(id, l2); 

        transacao.executeWithoutResult(t -> assertThat(service.travar(id).orElseThrow().encerrar(Instant.now())).isTrue());

        enviar(id, l4);
        enviar(id, l4); // última repetida
        enviar(id, l3); // a penúltima chega depois da última
        
        Medicao medicao = leituras.medicao(id).orElseThrow();
        transacao.executeWithoutResult(t -> assertThat(service.travar(id).orElseThrow()
                                       .concluir(medicao.inicialWh(), medicao.finalWh(), Instant.now())).isTrue());

        // O cálculo é 414.500 - 412.000 = 2.500 Wh. 2,5 kWh x 1,89 = 4,725, que arredonda para R$4,73.
        Recarga recarga = service.buscar("acme", id);
        assertThat(recarga.getEnergiaKwh()).isEqualByComparingTo("2.5");
        assertThat(recarga.getValor()).isEqualByComparingTo("4.73");
    }

    private void enviar(UUID recargaId, Envio l) throws Exception {
        mvc.perform(post("/leituras").contentType(MediaType.APPLICATION_JSON).content(
            """
                {"leituraId": "%s", "recargaId": "%s", "conectorId": "ACME-10", "sequencia": %d,
                 "medidorWh": %d, "medidoEm": "2026-12-15T10:20:30-03:00", "ultima": %b}
            """
                .formatted(l.leituraId(), recargaId, l.sequencia(), l.medidorWh(), l.ultima()))).andExpect(status().isNoContent());
    }
}
