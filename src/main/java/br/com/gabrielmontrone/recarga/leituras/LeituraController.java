package br.com.gabrielmontrone.recarga.leituras;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.UUID;

@RestController
@RequestMapping("/leituras")
class LeituraController {

    // Integer, Long e Boolean em vez dos primitivos: campo ausente vira 400, e não 0 ou false.
    record LeituraRecebida(@NotNull UUID leituraId, @NotNull UUID recargaId, @NotBlank String conectorId,
                           @NotNull @PositiveOrZero Integer sequencia, @NotNull @PositiveOrZero Long medidorWh,
                           @NotNull Instant medidoEm, @NotNull Boolean ultima) { }

    private final LeituraService service;

    LeituraController(LeituraService service) {
        this.service = service;
    }

    // Repetida e recusada também recebem 204: sem 2xx, o carregador reenvia a mesma leitura.
    @PostMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void receber(@Valid @RequestBody LeituraRecebida leitura) {
        service.receber(leitura);
    }
}
