package br.com.gabrielmontrone.recarga.recibos;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import tools.jackson.databind.json.JsonMapper;

import java.util.Optional;

// Guarda o recibo no S3. Não muda a recarga: quem decide é quem chama.
// NEVER: dá erro se houver transação aberta. Esperar o S3 com a recarga travada seguraria o banco.
@Component
@Transactional(propagation = Propagation.NEVER)
public class ReciboClient {

    private static final Logger log = LoggerFactory.getLogger(ReciboClient.class);

    private final S3Client s3;
    private final JsonMapper json;
    private final String bucket;

    ReciboClient(S3Client s3, JsonMapper json, @Value("${recibos.bucket}") String bucket) {
        this.s3 = s3;
        this.json = json;
        this.bucket = bucket;
    }

    // Devolve onde guardou, ou vazio se não deu certo.
    // A chave vem do id da recarga: guardar duas vezes sobrescreve o mesmo arquivo, com o mesmo conteúdo.
    public Optional<String> guardar(Recibo recibo) {
        String chave = recibo.tenantId() + "/" + recibo.recargaId() + ".json";
        try {
            s3.putObject(pedido -> pedido.bucket(bucket).key(chave).contentType("application/json"),
                    RequestBody.fromBytes(json.writeValueAsBytes(recibo)));
            log.info("Recibo da recarga {} guardado em {}/{}", recibo.recargaId(), bucket, chave);
            return Optional.of(chave);
        } catch (SdkException e) {
            log.warn("Recibo da recarga {} não foi guardado: {}", recibo.recargaId(), e.getMessage());
            return Optional.empty();
        }
    }
}
