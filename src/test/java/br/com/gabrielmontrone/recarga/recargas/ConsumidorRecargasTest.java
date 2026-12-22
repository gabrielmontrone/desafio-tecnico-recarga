package br.com.gabrielmontrone.recarga.recargas;

import br.com.gabrielmontrone.recarga.TestcontainersConfiguration;
import br.com.gabrielmontrone.recarga.carregador.CarregadorClient;
import br.com.gabrielmontrone.recarga.recibos.ReciboClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static br.com.gabrielmontrone.recarga.carregador.ResultadoInicio.INDISPONIVEL;
import static br.com.gabrielmontrone.recarga.carregador.ResultadoInicio.LIGADO;
import static br.com.gabrielmontrone.recarga.carregador.ResultadoInicio.SEM_CERTEZA;
import static br.com.gabrielmontrone.recarga.carregador.SituacaoConector.LIVRE;
import static br.com.gabrielmontrone.recarga.carregador.SituacaoConector.NOSSA;
import static br.com.gabrielmontrone.recarga.carregador.SituacaoConector.SEM_RESPOSTA;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// O carregador é falso, e a mensagem é entregue à mão: o teste escolhe a hora e a resposta de cada passo.
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
class ConsumidorRecargasTest {

    private static final String CONECTOR = "ACME-08";

    @MockitoBean CarregadorClient carregador;
    @MockitoBean ReciboClient recibos;

    @Autowired ConsumidorRecargas consumidor;
    @Autowired RecargaService service;
    @Autowired RecargaRepository repository;
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;

    UUID id;

    @BeforeEach
    void novaRecarga() {
        jdbc.update("DELETE FROM leitura");
        jdbc.update("DELETE FROM recarga");
        id = service.pedir("acme", CONECTOR).getId();
    }

    // ---------- Ligar ----------

    @Test
    void mensagemRepetidaLigaUmaVezSo() {
        when(carregador.iniciar(anyString(), any())).thenReturn(INDISPONIVEL);

        consumidor.aoReceber(id.toString());
        consumidor.aoReceber(id.toString());

        verify(carregador, times(1)).iniciar(CONECTOR, id);
    }

    // Conectores 02 e 03: a mesma queda, e só a consulta mostra a diferença.
    @Test
    void respostaPerdidaMasLigouViraCarregando() {
        when(carregador.iniciar(anyString(), any())).thenReturn(SEM_CERTEZA);
        when(carregador.consultar(anyString(), any())).thenReturn(NOSSA);

        passo();

        assertThat(estado()).isEqualTo(StatusRecarga.CARREGANDO);
    }

    @Test
    void respostaPerdidaENaoLigouTentaDeNovo() {
        when(carregador.iniciar(anyString(), any())).thenReturn(SEM_CERTEZA, LIGADO);
        when(carregador.consultar(anyString(), any())).thenReturn(LIVRE);

        passo();
        assertThat(estado()).isEqualTo(StatusRecarga.INICIANDO);

        passo();
        assertThat(estado()).isEqualTo(StatusRecarga.CARREGANDO);
    }

    @Test
    void naoLigouEmUmMinutoFalhaELiberaOConector() {
        when(carregador.iniciar(anyString(), any())).thenReturn(INDISPONIVEL);
        etapaComecouHa(61);

        passo();

        assertThat(estado()).isEqualTo(StatusRecarga.FALHOU);
        assertThat(service.pedir("acme", CONECTOR).getStatus()).isEqualTo(StatusRecarga.INICIANDO);
    }

    // Regra 3: sem notícia do conector, a recarga continua ativa até alguém ter certeza.
    @Test
    void semNoticiaAoLigarViraPendenciaENaoFalha() {
        when(carregador.iniciar(anyString(), any())).thenReturn(SEM_CERTEZA);
        when(carregador.consultar(anyString(), any())).thenReturn(SEM_RESPOSTA, SEM_RESPOSTA, NOSSA);
        etapaComecouHa(61);

        passo();
        assertThat(estado()).isEqualTo(StatusRecarga.PENDENTE);
        assertThatThrownBy(() -> service.pedir("acme", CONECTOR)).isInstanceOf(ConectorEmUsoException.class);

        passo();
        assertThat(estado()).isEqualTo(StatusRecarga.PENDENTE);

        passo();
        assertThat(estado()).isEqualTo(StatusRecarga.CARREGANDO);
        verify(carregador, times(1)).iniciar(CONECTOR, id);
    }

    // ---------- Desligar ----------

    @Test
    void desligaEEsperaAUltimaLeituraParaCobrar() throws Exception {
        when(carregador.parar(anyString(), any())).thenReturn(true);
        carregarEEncerrar();

        passo();
        assertThat(estado()).isEqualTo(StatusRecarga.ENCERRANDO);

        lerMedidor(4, 414_500, true);
        assertThat(venceu()).isTrue();
        passo();

        // 414.500 - 412.000 = 2.500 Wh. 2,5 kWh x 1,89 = 4,725, que arredonda para 4,73.
        Recarga recarga = service.buscar("acme", id);
        assertThat(recarga.getStatus()).isEqualTo(StatusRecarga.CONCLUIDA);
        assertThat(recarga.getEnergiaKwh()).isEqualByComparingTo("2.5");
        assertThat(recarga.getValor()).isEqualByComparingTo("4.73");
    }

    // Regra 3: nem com a última leitura em mãos fechamos sem o carregador confirmar.
    @Test
    void semConfirmacaoDoDesligamentoNuncaConclui() throws Exception {
        when(carregador.parar(anyString(), any())).thenReturn(false, false, false, true);
        carregarEEncerrar();
        lerMedidor(4, 414_500, true);

        passo();
        assertThat(estado()).isEqualTo(StatusRecarga.ENCERRANDO);

        etapaComecouHa(61);
        passo();
        assertThat(estado()).isEqualTo(StatusRecarga.PENDENTE);

        passo();
        assertThat(estado()).isEqualTo(StatusRecarga.PENDENTE);

        passo();
        assertThat(estado()).isEqualTo(StatusRecarga.CONCLUIDA);
    }

    @Test
    void semUltimaLeituraViraPendenciaESeResolveSeElaChegar() throws Exception {
        when(carregador.parar(anyString(), any())).thenReturn(true);
        carregarEEncerrar();
        etapaComecouHa(181);

        passo();
        Recarga pendente = service.buscar("acme", id);
        assertThat(pendente.getStatus()).isEqualTo(StatusRecarga.PENDENTE);
        assertThat(pendente.getValor()).isNull();
        assertThat(pendente.getMotivo()).isNotBlank();
        assertThat(venceu()).isFalse();

        lerMedidor(4, 414_500, true);
        assertThat(venceu()).isTrue();
        passo();
        assertThat(estado()).isEqualTo(StatusRecarga.CONCLUIDA);
    }

    // ---------- Recibo ----------

    // S3 fora do ar: a recarga já está concluída e o conector livre. Só o recibo espera.
    @Test
    void reciboQueFalhaNaoPrendeARecargaETentadoDeNovo() throws Exception {
        when(carregador.parar(anyString(), any())).thenReturn(true);
        when(recibos.guardar(any())).thenReturn(Optional.empty(), Optional.of("acme/recibo.json"));
        carregarEEncerrar();
        lerMedidor(4, 414_500, true);
        passo();

        passo();
        assertThat(estado()).isEqualTo(StatusRecarga.CONCLUIDA);
        assertThat(service.pedir("acme", CONECTOR).getStatus()).isEqualTo(StatusRecarga.INICIANDO);
        assertThat(repository.idsComAcaoVencida(Instant.now().plusSeconds(11))).contains(id);

        passo();
        assertThat(repository.idsComAcaoVencida(Instant.now().plusSeconds(3600))).doesNotContain(id);
    }

    // ---------- Varredura ----------

    // Regra 5: a aplicação caiu com a recarga reservada, ou a mensagem se perdeu. O banco lembra.
    @Test
    void recargaAbandonadaVoltaQuandoAReservaVence() {
        assertThat(service.reservar(id)).isPresent();
        Instant agora = Instant.now();

        assertThat(repository.idsComAcaoVencida(agora)).isEmpty();
        assertThat(repository.idsComAcaoVencida(agora.plusSeconds(31))).containsExactly(id);
    }

    @Test
    void recargaCarregandoNaoEPublicadaDeNovo() {
        service.mudar(id, Recarga::marcarCarregando);

        assertThat(repository.idsComAcaoVencida(Instant.now().plusSeconds(3600))).isEmpty();
    }

    // ---------- Auxiliares ----------

    // Faz o próximo passo vencer e entrega a mensagem.
    private void passo() {
        jdbc.update("UPDATE recarga SET proxima_acao_em = ? WHERE id = ?", hora(-1), id.toString());
        consumidor.aoReceber(id.toString());
    }

    private void etapaComecouHa(int segundos) {
        jdbc.update("UPDATE recarga SET etapa_desde = ? WHERE id = ?", hora(-segundos), id.toString());
    }

    private String hora(int segundos) {
        return Instant.now().plusSeconds(segundos).toString().substring(0, 23).replace('T', ' ');
    }

    private void carregarEEncerrar() throws Exception {
        lerMedidor(0, 412_000, false);
        service.encerrar("acme", id);
    }

    private void lerMedidor(int sequencia, long medidorWh, boolean ultima) throws Exception {
        mvc.perform(post("/leituras").contentType(MediaType.APPLICATION_JSON).content("""
                {"leituraId": "%s", "recargaId": "%s", "conectorId": "%s", "sequencia": %d,
                 "medidorWh": %d, "medidoEm": "2026-12-15T10:20:30-03:00", "ultima": %b}
                """.formatted(UUID.randomUUID(), id, CONECTOR, sequencia, medidorWh, ultima)))
                .andExpect(status().isNoContent());
    }

    private boolean venceu() {
        return repository.idsComAcaoVencida(Instant.now()).contains(id);
    }

    private StatusRecarga estado() {
        return service.buscar("acme", id).getStatus();
    }
}
