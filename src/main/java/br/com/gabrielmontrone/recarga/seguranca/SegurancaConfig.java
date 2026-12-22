package br.com.gabrielmontrone.recarga.seguranca;

import jakarta.servlet.DispatcherType;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.web.SecurityFilterChain;

import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;

@Configuration
class SegurancaConfig {

    @Bean
    SecurityFilterChain regrasDeAcesso(HttpSecurity http) throws Exception {
        return http
                // CSRF protege login por cookie; aqui o token vem no cabeçalho, em cada requisição.
                .csrf(csrf -> csrf.disable())
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(rotas -> rotas
                        // Sem isto, um 404 ou 409 passaria pela página de erro e viraria 401.
                        .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        // O carregador não manda token (o simulador não oferece nenhum).
                        .requestMatchers(HttpMethod.POST, "/leituras").permitAll()
                        .requestMatchers("/actuator/health", "/actuator/prometheus").permitAll()
                        .anyRequest().authenticated())
                .oauth2ResourceServer(oauth2 -> oauth2.jwt(Customizer.withDefaults()))
                .build();
    }

    // Confere a assinatura (HS256, com o mesmo segredo do simulador) e a validade do token.
    @Bean
    JwtDecoder jwtDecoder(@Value("${jwt.secret}") String segredo) {
        var chave = new SecretKeySpec(segredo.getBytes(StandardCharsets.UTF_8), "HmacSHA256");
        return NimbusJwtDecoder.withSecretKey(chave).macAlgorithm(MacAlgorithm.HS256).build();
    }
}
