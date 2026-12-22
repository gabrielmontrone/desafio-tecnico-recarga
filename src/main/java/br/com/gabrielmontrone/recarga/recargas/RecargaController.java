package br.com.gabrielmontrone.recarga.recargas;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.util.UUID;

@RestController
@RequestMapping("/recargas")
class RecargaController {

    record PedidoRecarga(@NotBlank String conectorId) { }

    record RecargaAceita(UUID id, StatusRecarga status) { }

    record RecargaDetalhe(UUID id, String conectorId, StatusRecarga status, 
                          BigDecimal energiaKwh, BigDecimal valor, String motivo) { }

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

    @PostMapping("/{id}/encerrar")
    @ResponseStatus(HttpStatus.ACCEPTED)
    RecargaAceita encerrar(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        Recarga recarga = service.encerrar(jwt.getClaimAsString("tenant_id"), id);
        return new RecargaAceita(recarga.getId(), recarga.getStatus());
    }

    @GetMapping("/{id}")
    RecargaDetalhe buscar(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        Recarga recarga = service.buscar(jwt.getClaimAsString("tenant_id"), id);
        return new RecargaDetalhe(recarga.getId(), recarga.getConectorId(), recarga.getStatus(),
                                  recarga.getEnergiaKwh(), recarga.getValor(), recarga.getMotivo());
    }
}