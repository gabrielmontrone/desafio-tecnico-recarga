package br.com.gabrielmontrone.recarga.recargas;

import br.com.gabrielmontrone.recarga.TestcontainersConfiguration;
import com.nimbusds.jose.jwk.source.ImmutableSecret;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
class EncerrarRecargaTest {

    @Autowired MockMvc mvc;
    @Autowired RecargaService service;
    @Autowired JdbcTemplate jdbc;
    @Value("${jwt.secret}") String segredo;

    UUID id;

    @BeforeEach
    void novaRecarga() {
        jdbc.update("DELETE FROM leitura");
        jdbc.update("DELETE FROM recarga");
        id = service.pedir("acme", "ACME-09").getId();
    }

    @Test
    void encerraUmaVezERepetirNaoTemEfeito() throws Exception {
        service.mudar(id, Recarga::marcarCarregando);

        assertThat(encerrar("acme")).isEqualTo(202);
        Instant pedidoEm = etapaDesde();

        assertThat(encerrar("acme")).isEqualTo(202);
        assertThat(status()).isEqualTo(StatusRecarga.ENCERRANDO);
        assertThat(etapaDesde()).isEqualTo(pedidoEm);
    }

    // Regra 4: a recarga de outra rede responde como inexistente, e nada muda nela.
    @Test
    void outraRedeNaoEncerra() throws Exception {
        service.mudar(id, Recarga::marcarCarregando);

        assertThat(encerrar("beta")).isEqualTo(404);
        assertThat(status()).isEqualTo(StatusRecarga.CARREGANDO);
    }

    @Test
    void aindaLigandoRecusa() throws Exception {
        assertThat(encerrar("acme")).isEqualTo(409);
        assertThat(status()).isEqualTo(StatusRecarga.INICIANDO);
    }

    @Test
    void semTokenRecusa() throws Exception {
        assertThat(mvc.perform(post("/recargas/" + id + "/encerrar")).andReturn().getResponse().getStatus()).isEqualTo(401);
    }

    private int encerrar(String tenant) throws Exception {
        return mvc.perform(post("/recargas/" + id + "/encerrar").header("Authorization", "Bearer " + token(tenant)))
                .andReturn().getResponse().getStatus();
    }

    private String token(String tenant) {
        var encoder = new NimbusJwtEncoder(new ImmutableSecret<>(segredo.getBytes(StandardCharsets.UTF_8)));
        var dados = JwtClaimsSet.builder().claim("tenant_id", tenant).expiresAt(Instant.now().plusSeconds(60)).build();
        return encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), dados)).getTokenValue();
    }

    private StatusRecarga status() {
        return service.buscar("acme", id).getStatus();
    }

    private Instant etapaDesde() {
        return jdbc.queryForObject("SELECT etapa_desde FROM recarga WHERE id = ?", java.sql.Timestamp.class, id.toString()).toInstant();
    }
}
