package br.com.gabrielmontrone.recarga.leituras;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;

import java.time.Instant;
import java.util.UUID;

// Registro do que o medidor informou: depois de gravada, não muda.
@Entity
class Leitura {

    // Gerado pelo carregador. A repetida traz o mesmo id.
    @Id
    private UUID leituraId;

    private UUID recargaId;
    private int sequencia;
    private long medidorWh;
    private boolean ultima;
    private Instant medidoEm;
    private Instant recebidaEm;

    protected Leitura() { }

    Leitura(UUID leituraId, UUID recargaId, int sequencia, long medidorWh, boolean ultima,
            Instant medidoEm, Instant recebidaEm) {
        this.leituraId = leituraId;
        this.recargaId = recargaId;
        this.sequencia = sequencia;
        this.medidorWh = medidorWh;
        this.ultima = ultima;
        this.medidoEm = medidoEm;
        this.recebidaEm = recebidaEm;
    }

    long getMedidorWh() {
        return medidorWh;
    }
}
