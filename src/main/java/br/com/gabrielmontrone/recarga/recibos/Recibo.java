package br.com.gabrielmontrone.recarga.recibos;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

// O conteúdo do arquivo. Vem todo da recarga gravada, então gerar de novo dá o mesmo recibo.
public record Recibo(UUID recargaId, String tenantId, String conectorId, BigDecimal energiaKwh,
                     BigDecimal tarifaPorKwh, BigDecimal valor, Instant concluidaEm) { }
