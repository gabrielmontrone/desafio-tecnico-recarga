package br.com.gabrielmontrone.recarga.recibos;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.auth.credentials.AnonymousCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;

import java.net.URI;
import java.time.Duration;

@Configuration
class S3Config {

    // Com endpoint, fala com o emulador, sem credencial. Vazio, fala com a AWS, com a permissão da máquina (IAM).
    @Bean
    S3Client s3Client(@Value("${recibos.endpoint}") String endpoint,
                      @Value("${recibos.regiao}") String regiao,
                      @Value("${recibos.timeout}") Duration timeout) {
        // Vale para o total, somando as tentativas do SDK. Precisa caber na reserva de 30 s da recarga.
        var builder = S3Client.builder()
                .region(Region.of(regiao))
                .overrideConfiguration(c -> c.apiCallTimeout(timeout));
        if (!endpoint.isBlank()) {
            builder.endpointOverride(URI.create(endpoint))
                    .forcePathStyle(true)
                    .credentialsProvider(AnonymousCredentialsProvider.create());
        }
        return builder.build();
    }
}
