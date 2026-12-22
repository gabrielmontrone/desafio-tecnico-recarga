package br.com.gabrielmontrone.recarga.recibos;

import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import software.amazon.awssdk.services.s3.S3Client;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

// Sem Spring: o cliente de verdade contra o mesmo emulador do Compose.
@Testcontainers
class ReciboClientTest {

    @Container
    static final GenericContainer<?> EMULADOR = new GenericContainer<>("adobe/s3mock:5.2.3")
            .withEnv("COM_ADOBE_TESTING_S3MOCK_STORE_INITIAL_BUCKETS", "recibos")
            .withExposedPorts(9090)
            .waitingFor(Wait.forHttp("/recibos?list-type=2").forPort(9090));

    final JsonMapper json = JsonMapper.builder().build();
    final Recibo recibo = new Recibo(UUID.randomUUID(), "acme", "ACME-02", new BigDecimal("2.500"),
            new BigDecimal("1.8900"), new BigDecimal("4.73"), Instant.parse("2026-12-22T20:00:00Z"));

    @Test
    void guardaNaPastaDaRedeERepetirSobrescreve() {
        S3Client s3 = s3("http://localhost:" + EMULADOR.getMappedPort(9090));
        ReciboClient client = new ReciboClient(s3, json, "recibos");

        String chave = client.guardar(recibo).orElseThrow();
        assertThat(client.guardar(recibo)).contains(chave);

        assertThat(chave).isEqualTo("acme/" + recibo.recargaId() + ".json");
        assertThat(s3.listObjectsV2(p -> p.bucket("recibos")).contents()).hasSize(1);

        JsonNode guardado = json.readTree(s3.getObjectAsBytes(p -> p.bucket("recibos").key(chave)).asByteArray());
        assertThat(guardado.get("conectorId").asString()).isEqualTo("ACME-02");
        assertThat(guardado.get("valor").decimalValue()).isEqualByComparingTo("4.73");
        assertThat(guardado.get("concluidaEm").asString()).isEqualTo("2026-12-22T20:00:00Z");
    }

    @Test
    void s3ForaDoArDevolveVazio() {
        assertThat(new ReciboClient(s3("http://localhost:1"), json, "recibos").guardar(recibo)).isEmpty();
    }

    private S3Client s3(String endpoint) {
        return new S3Config().s3Client(endpoint, "sa-east-1", Duration.ofSeconds(10));
    }
}
