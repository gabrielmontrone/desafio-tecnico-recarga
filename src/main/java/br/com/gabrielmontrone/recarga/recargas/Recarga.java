package br.com.gabrielmontrone.recarga.recargas;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;

import java.math.BigDecimal;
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

    boolean marcarCarregando(Instant agora) {
        boolean ligando = status == StatusRecarga.INICIANDO || etapaPendente == EtapaPendente.INICIANDO;

        if (!ligando) {
            return false;
        }

        mudarPara(StatusRecarga.CARREGANDO, null, agora);
        return true;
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
}