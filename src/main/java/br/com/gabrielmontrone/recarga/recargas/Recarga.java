package br.com.gabrielmontrone.recarga.recargas;

import br.com.gabrielmontrone.recarga.recibos.Recibo;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

@Entity
public class Recarga {

    // Maior que o pior caso de um passo: iniciar (1 s + 5 s) e consultar (1 s + 5 s).
    private static final Duration RESERVA = Duration.ofSeconds(30);
    private static final Duration PRAZO_PARA_LIGAR = Duration.ofSeconds(60);
    private static final Duration PRAZO_PARA_DESLIGAR = Duration.ofSeconds(60);
    // Maior que os 2 minutos em que o carregador insiste em entregar uma leitura.
    private static final Duration PRAZO_DA_LEITURA_FINAL = Duration.ofMinutes(3);
    private static final Duration ESPERA_DA_PENDENCIA = Duration.ofSeconds(30);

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
        if (!estaDesligando()) {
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

    // ---------- Próximo passo, usado pelo consumidor ----------

    // Só um consumidor por vez: quem reserva empurra a próxima ação, e a mensagem repetida sai sem fazer nada.
    // Se a aplicação cair no meio, a reserva vence e a recarga volta a ser trabalhada.
    boolean reservar(Instant agora) {
        if (proximaAcaoEm == null || proximaAcaoEm.isAfter(agora)) {
            return false;
        }
        proximaAcaoEm = agora.plus(RESERVA);
        return true;
    }

    // Com certeza está desligado, mas ainda pode ligar.
    void naoLigou(Instant agora) {
        if (!estaLigando()) {
            return;
        }

        if (status == StatusRecarga.PENDENTE || passouDoPrazo(PRAZO_PARA_LIGAR, agora)) {
            falhar("O conector não ligou em 60 segundos", agora);
        } else {
            tentarDeNovo(agora);
        }
    }

    // Não sabemos se ligou: nunca vira FALHOU, porque o conector pode estar ligado (regra 3).
    void semNoticiaAoLigar(Instant agora) {
        if (!estaLigando()) {
            return;
        }

        if (status == StatusRecarga.PENDENTE) {
            proximaAcaoEm = agora.plus(ESPERA_DA_PENDENCIA);
        } else if (passouDoPrazo(PRAZO_PARA_LIGAR, agora)) {
            pendenciar(EtapaPendente.INICIANDO, "O carregador não responde: não sabemos se o conector ligou",
                    agora.plus(ESPERA_DA_PENDENCIA), agora);
        } else {
            tentarDeNovo(agora);
        }
    }

    // Não sabemos se desligou: nunca vira CONCLUIDA, porque o conector pode estar ligado (regra 3).
    void semNoticiaAoDesligar(Instant agora) {
        if (!estaDesligando()) {
            return;
        }

        if (status == StatusRecarga.PENDENTE) {
            proximaAcaoEm = agora.plus(ESPERA_DA_PENDENCIA);
        } else if (passouDoPrazo(PRAZO_PARA_DESLIGAR, agora)) {
            pendenciar(EtapaPendente.ENCERRANDO, "O carregador não responde: não sabemos se o conector desligou",
                    agora.plus(ESPERA_DA_PENDENCIA), agora);
        } else {
            tentarDeNovo(agora);
        }
    }

    // Desligou, mas falta a leitura 0 ou a última. Não inventamos valor: espera, e depois vira pendência.
    // Se a leitura chegar, receberLeitura adianta o próximo passo, inclusive depois de virar pendência.
    void semLeituraFinal(Instant agora) {
        if (!estaDesligando()) {
            return;
        }

        if (etapaPendente == EtapaPendente.LEITURA_FINAL) {
            proximaAcaoEm = null;
        } else if (status == StatusRecarga.PENDENTE || passouDoPrazo(PRAZO_DA_LEITURA_FINAL, agora)) {
            pendenciar(EtapaPendente.LEITURA_FINAL, "O conector desligou, mas falta leitura para calcular o valor", null, agora);
        } else {
            proximaAcaoEm = etapaDesde.plus(PRAZO_DA_LEITURA_FINAL);
        }
    }

    // O recibo não muda o status: a recarga já terminou, e o conector já está livre.
    void reciboGuardado(String chave) {
        reciboChave = chave;
        tentativas = 0;
        proximaAcaoEm = null;
    }

    // Tenta para sempre: o recibo pode atrasar, mas não pode faltar.
    void reciboNaoGuardado(Instant agora) {
        if (status == StatusRecarga.CONCLUIDA && reciboChave == null) {
            tentarDeNovo(agora);
        }
    }

    // ---------- Leitura do carregador, chamada pelo pacote leituras ----------

    // Devolve false, sem mudar nada, quando a leitura não combina com esta recarga.
    // Quem chama precisa ter travado a recarga antes (RecargaService.travar).
    public boolean receberLeitura(String conectorId, int sequencia, boolean ultima, Instant agora) {
        if (!this.conectorId.equals(conectorId)) {
            return false;
        }
        // O conector só desliga a nosso pedido, então a última só pode vir ao encerrar.
        if (ultima && !estaDesligando()) {
            return false;
        }

        // Chegou leitura: o conector ligou, mesmo que a resposta do /iniciar tenha se perdido.
        marcarCarregando(agora);

        // O valor precisa da sequência 0 e da última, e qualquer uma pode ser a que faltava.
        if (estaDesligando() && (ultima || sequencia == 0)) {
            proximaAcaoEm = agora;
        }
        return true;
    }

    public boolean falhou() {
        return status == StatusRecarga.FALHOU;
    }

    // ---------- Auxiliares das mudanças ----------

    boolean estaLigando() {
        return status == StatusRecarga.INICIANDO || etapaPendente == EtapaPendente.INICIANDO;
    }

    private boolean estaDesligando() {
        return status == StatusRecarga.ENCERRANDO
                || etapaPendente == EtapaPendente.ENCERRANDO
                || etapaPendente == EtapaPendente.LEITURA_FINAL;
    }

    private boolean passouDoPrazo(Duration prazo, Instant agora) {
        return !agora.isBefore(etapaDesde.plus(prazo));
    }

    // Espera 1, 2, 4, 8 e depois sempre 10 segundos.
    private void tentarDeNovo(Instant agora) {
        long espera = tentativas < 4 ? 1L << tentativas : 10;
        tentativas++;
        proximaAcaoEm = agora.plusSeconds(espera);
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

    EtapaPendente getEtapaPendente() {
        return etapaPendente;
    }

    String getConectorId() {
        return conectorId;
    }

    BigDecimal getEnergiaKwh() {
        return energiaWh == null ? null : BigDecimal.valueOf(energiaWh, 3);
    }

    // Só para recarga CONCLUIDA. Nela, etapaDesde é a hora em que concluiu.
    Recibo recibo() {
        return new Recibo(id, tenantId, conectorId, getEnergiaKwh(), tarifa, valor, etapaDesde);
    }

    BigDecimal getValor() {
        return valor;
    }

    String getMotivo() {
        return motivo;
    }
}