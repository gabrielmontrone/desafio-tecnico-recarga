package br.com.gabrielmontrone.recarga.recargas;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.UUID;

@Entity
public class Recarga {

    @Id
    private UUID id;

    private String tenantId;
    private String conectorId;
    private String conectorAtivo;

    @Enumerated(EnumType.STRING)
    private StatusRecarga status;

    @Enumerated(EnumType.STRING)
    private EtapaPendente etapaPendente;

    private String motivo;
    private BigDecimal tarifa;
    private Long energiaWh;
    private BigDecimal valor;
    private Instant etapaDesde;
    private int tentativas;
    private Instant proximaAcaoEm;
    private String reciboChave;
    private Instant criadaEm;

    protected Recarga() { }

    // ---------- Criação ----------

    public static Recarga nova(String tenantId, String conectorId, BigDecimal tarifa, Instant agora) {
        Recarga r = new Recarga();
        r.id = UUID.randomUUID();
        r.tenantId = tenantId;
        r.conectorId = conectorId;
        r.conectorAtivo = conectorId;
        r.status = StatusRecarga.INICIANDO;
        r.tarifa = tarifa;
        r.etapaDesde = agora;
        r.tentativas = 0;
        r.proximaAcaoEm = agora;
        r.criadaEm = agora;
        return r;
    }

    // ---------- Mudanças de estado ----------
    // Devolvem false, sem mudar nada, quando o estado atual não permite.

    boolean marcarCarregando(Instant agora) {
        if (!estaLigando()) {
            return false;
        }

        mudarPara(StatusRecarga.CARREGANDO, null, agora);
        return true;
    }

    boolean falhar(String motivo, Instant agora) {
        if (!estaLigando()) {
            return false;
        }
        mudarPara(StatusRecarga.FALHOU, null, agora);
        this.motivo = motivo;
        return true;
    }

    boolean encerrar(Instant agora) {
        if (status != StatusRecarga.CARREGANDO) {
            return false;
        }

        mudarPara(StatusRecarga.ENCERRANDO, agora, agora);
        return true;
    }

    boolean concluir(long medidorInicialWh, long medidorFinalWh, Instant agora) {
        boolean encerrando =
            status == StatusRecarga.ENCERRANDO || etapaPendente == EtapaPendente.ENCERRANDO || etapaPendente == EtapaPendente.LEITURA_FINAL;

        if (!encerrando) {
            return false;
        }

        // Próxima ação = agora: falta subir o recibo.
        mudarPara(StatusRecarga.CONCLUIDA, agora, agora);
        energiaWh = medidorFinalWh - medidorInicialWh;

        valor = tarifa.multiply(BigDecimal.valueOf(energiaWh)).movePointLeft(3).setScale(2, RoundingMode.HALF_UP);
        return true;
    }

    boolean pendenciar(EtapaPendente etapa, String motivo, Instant proximaAcao, Instant agora) {
        boolean coerente = switch (etapa) {
            case INICIANDO -> status == StatusRecarga.INICIANDO;
            case ENCERRANDO -> status == StatusRecarga.ENCERRANDO;
            case LEITURA_FINAL -> status == StatusRecarga.ENCERRANDO || etapaPendente == EtapaPendente.ENCERRANDO;
        };

        if (!coerente) {
            return false;
        }

        mudarPara(StatusRecarga.PENDENTE, proximaAcao, agora);
        etapaPendente = etapa;
        this.motivo = motivo;
        return true;
    }

    // ---------- Auxiliares das mudanças ----------

    private boolean estaLigando() {
        return status == StatusRecarga.INICIANDO || etapaPendente == EtapaPendente.INICIANDO;
    }

    private void mudarPara(StatusRecarga novo, Instant proximaAcao, Instant agora) {
        status = novo;
        conectorAtivo = novo.ehFinal() ? null : conectorId;
        etapaPendente = null;
        motivo = null;
        etapaDesde = agora;
        tentativas = 0;
        proximaAcaoEm = proximaAcao;
    }

    // ---------- Leitura, para a API ----------

    UUID getId() {
        return id;
    }

    StatusRecarga getStatus() {
        return status;
    }

    String getConectorId() {
        return conectorId;
    }

    BigDecimal getEnergiaKwh() {
        return energiaWh == null ? null : BigDecimal.valueOf(energiaWh, 3);
    }

    BigDecimal getValor() {
        return valor;
    }

    String getMotivo() {
        return motivo;
    }
}