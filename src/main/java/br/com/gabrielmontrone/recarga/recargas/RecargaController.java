package br.com.gabrielmontrone.recarga.recargas;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/recargas")
class RecargaController {

    record PedidoRecarga(@NotBlank String conectorId) { }

    record RecargaAceita(UUID id, StatusRecarga status) { }

    private final RecargaService service;

    RecargaController(RecargaService service) {
        this.service = service;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.ACCEPTED)
    RecargaAceita pedir(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody PedidoRecarga pedido) {
        Recarga recarga = service.pedir(jwt.getClaimAsString("tenant_id"), pedido.conectorId());
        return new RecargaAceita(recarga.getId(), recarga.getStatus());
    }
}