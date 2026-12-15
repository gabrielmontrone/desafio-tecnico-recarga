import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Base64;
import java.util.Comparator;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Simulador dos carregadores para o desafio técnico. Java 21, um arquivo só, sem dependências.
 *
 *   java SimuladorCarregadores.java
 *
 * Variáveis de ambiente
 *   PORT          porta HTTP (padrão 8099)
 *   LEITURAS_URL  para onde os carregadores mandam as leituras (padrão http://localhost:8080/leituras)
 *   JWT_SECRET    segredo que assina os tokens de teste; use o mesmo valor na sua aplicação
 *
 * Rotas
 *   POST /conectores/{id}/iniciar   {"recargaId": "..."}   liga o conector
 *   POST /conectores/{id}/parar     {"recargaId": "..."}   desliga o conector
 *   GET  /conectores/{id}           situação agora
 *   GET  /token?tenant=acme         token de teste (faz o papel do login); tenants: acme e beta
 *   GET  /extrato                   o que os carregadores registraram, só para você conferir
 *   POST /reset                     desliga tudo e apaga o extrato
 *
 * O número do conector escolhe o comportamento do "iniciar" (a tabela está no enunciado).
 * O tempo corre acelerado: poucos segundos de recarga já somam alguns kWh.
 */
public class SimuladorCarregadores {

    record Tenant(String prefixo, BigDecimal tarifaPorKwh) {}

    static final Map<String, Tenant> TENANTS = Map.of(
            "acme", new Tenant("ACME", new BigDecimal("1.89")),
            "beta", new Tenant("BETA", new BigDecimal("2.35")));

    static final int CONECTORES_POR_TENANT = 20;
    static final Duration INDISPONIBILIDADE = Duration.ofSeconds(30);
    static final Duration INSISTENCIA = Duration.ofMinutes(2);
    static final ZoneId SAO_PAULO = ZoneId.of("America/Sao_Paulo");

    static final Map<String, Conector> conectores = new ConcurrentSkipListMap<>();
    static final Map<String, Recarga> recargas = new ConcurrentHashMap<>();

    static final String SEGREDO = ambiente("JWT_SECRET", "segredo-so-para-desenvolvimento-local-2026");
    static final URI LEITURAS_URL = URI.create(ambiente("LEITURAS_URL", "http://localhost:8080/leituras"));
    static final HttpClient cliente = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(1)).build();

    public static void main(String[] args) throws IOException {
        TENANTS.values().forEach(t -> {
            for (int n = 1; n <= CONECTORES_POR_TENANT; n++) {
                Conector c = new Conector("%s-%02d".formatted(t.prefixo(), n), n, t.tarifaPorKwh());
                conectores.put(c.id, c);
            }
        });
        int porta = Integer.parseInt(ambiente("PORT", "8099"));
        HttpServer servidor = HttpServer.create(new InetSocketAddress(porta), 0);
        servidor.createContext("/conectores/", SimuladorCarregadores::conector);
        servidor.createContext("/token", SimuladorCarregadores::token);
        servidor.createContext("/extrato", SimuladorCarregadores::extrato);
        servidor.createContext("/reset", SimuladorCarregadores::reset);
        servidor.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        servidor.start();
        log("Carregadores na porta " + porta + ", leituras para " + LEITURAS_URL);
    }

    // ---------------------------------------------------------------- carregadores

    /** Uma recarga do ponto de vista do carregador. */
    static class Recarga {
        final String id;
        final Conector conector;
        final Instant primeiraChamada = Instant.now();
        int chamadas;
        boolean ligou;
        volatile boolean encerrada;
        int sequencia;
        long medidorInicialWh;
        long medidorFinalWh;
        volatile int leiturasPerdidas;

        Recarga(String id, Conector conector) {
            this.id = id;
            this.conector = conector;
        }
    }

    record Leitura(String leituraId, Recarga recarga, int sequencia, long medidorWh, String medidoEm, boolean ultima) {
        String json() {
            return ("{\"leituraId\": \"%s\", \"recargaId\": \"%s\", \"conectorId\": \"%s\", \"sequencia\": %d, "
                    + "\"medidorWh\": %d, \"medidoEm\": \"%s\", \"ultima\": %b}")
                    .formatted(leituraId, recarga.id, recarga.conector.id, sequencia, medidorWh, medidoEm, ultima);
        }
    }

    static class Conector {
        final String id;
        final int numero;
        final BigDecimal tarifa;
        /** Medidor acumulado do equipamento: nunca volta a zero entre recargas. */
        long medidorWh = ThreadLocalRandom.current().nextLong(100_000, 900_000);
        Recarga atual;

        Conector(String id, int numero, BigDecimal tarifa) {
            this.id = id;
            this.numero = numero;
            this.tarifa = tarifa;
        }

        synchronized boolean ligar(Recarga r) {
            if (atual != null) return false;
            atual = r;
            r.ligou = true;
            r.medidorInicialWh = medidorWh;
            r.medidorFinalWh = medidorWh;
            Leitura primeira = leitura(r, false);
            Thread.startVirtualThread(() -> {
                entregar(primeira, false);
                while (medir(r)) { /* uma leitura por segundo, até desligar */ }
            });
            return true;
        }

        boolean medir(Recarga r) {
            pausar(Duration.ofSeconds(1));
            Leitura l;
            synchronized (this) {
                if (r.encerrada) return false;
                consumir(r, 90, 150);
                l = leitura(r, false);
            }
            entregar(l, l.sequencia() % 4 == 1);
            return true;
        }

        /** A penúltima leitura sempre atrasa e chega depois da última. */
        synchronized boolean desligar(String recargaId) {
            Recarga r = atual;
            if (r == null || !r.id.equals(recargaId)) return false;
            consumir(r, 40, 90);
            entregar(leitura(r, false), true);
            consumir(r, 40, 90);
            entregar(leitura(r, true), false);
            r.encerrada = true;
            atual = null;
            return true;
        }

        synchronized String recargaAtual() {
            return atual == null ? null : atual.id;
        }

        private void consumir(Recarga r, int min, int max) {
            medidorWh += ThreadLocalRandom.current().nextInt(min, max);
            r.medidorFinalWh = medidorWh;
            r.sequencia++;
        }

        private Leitura leitura(Recarga r, boolean ultima) {
            return new Leitura(UUID.randomUUID().toString(), r, r.sequencia, medidorWh,
                    OffsetDateTime.now(SAO_PAULO).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME), ultima);
        }
    }

    /** Rede de campo: algumas leituras atrasam, outras chegam duas vezes. */
    static void entregar(Leitura l, boolean atrasada) {
        long atraso = atrasada ? 2500 : 0;
        Thread.startVirtualThread(() -> enviar(l, atraso));
        if (l.ultima() || l.sequencia() % 3 == 0) {
            Thread.startVirtualThread(() -> enviar(l, atraso + 700));
        }
    }

    /** Sem 2xx em 2 segundos, tenta de novo a cada segundo. Depois de 2 minutos desiste, e a leitura se perde. */
    static void enviar(Leitura l, long atraso) {
        pausar(Duration.ofMillis(atraso));
        HttpRequest requisicao = HttpRequest.newBuilder(LEITURAS_URL)
                .timeout(Duration.ofSeconds(2))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(l.json()))
                .build();
        Instant limite = Instant.now().plus(INSISTENCIA);
        while (Instant.now().isBefore(limite)) {
            try {
                int status = cliente.send(requisicao, HttpResponse.BodyHandlers.discarding()).statusCode();
                if (status >= 200 && status < 300) return;
            } catch (IOException e) {
                // sem resposta: tenta de novo
            } catch (InterruptedException e) {
                return;
            }
            pausar(Duration.ofSeconds(1));
        }
        l.recarga().leiturasPerdidas++;
        log(l.recarga().conector.id + " desistiu de entregar a leitura " + l.sequencia());
    }

    // ---------------------------------------------------------------- rotas

    static void conector(HttpExchange http) throws IOException {
        String[] partes = http.getRequestURI().getPath().split("/");
        Conector c = partes.length > 2 ? conectores.get(partes[2]) : null;
        if (c == null) {
            responder(http, 404, erro("CONECTOR_DESCONHECIDO"));
            return;
        }
        if (http.getRequestMethod().equals("GET") && partes.length == 3) {
            String dono = c.recargaAtual();
            responder(http, 200, "{\"conectorId\": \"%s\", \"situacao\": \"%s\", \"recargaId\": %s}\n".formatted(
                    c.id, dono == null ? "LIVRE" : "CARREGANDO", dono == null ? "null" : "\"" + dono + "\""));
            return;
        }
        String recargaId = campo(new String(http.getRequestBody().readAllBytes(), StandardCharsets.UTF_8), "recargaId");
        if (recargaId.isEmpty()) {
            responder(http, 400, erro("RECARGA_ID_OBRIGATORIO"));
        } else if (partes.length == 4 && partes[3].equals("iniciar")) {
            iniciar(http, c, recargaId);
        } else if (partes.length == 4 && partes[3].equals("parar")) {
            parar(http, c, recargaId);
        } else {
            responder(http, 404, erro("ROTA_DESCONHECIDA"));
        }
    }

    static void iniciar(HttpExchange http, Conector c, String recargaId) throws IOException {
        Recarga r = recargas.computeIfAbsent(recargaId, id -> new Recarga(id, c));
        int chamada;
        synchronized (r) {
            chamada = ++r.chamadas;
        }
        pausar(Duration.ofMillis(150));
        if (r.encerrada) {
            responder(http, 409, erro("RECARGA_ENCERRADA"));
            return;
        }

        switch (c.numero) {
            case 2 -> {
                if (chamada == 1 && c.ligar(r)) derrubar(http); else ligarOuRecusar(http, c, r);
            }
            case 3 -> {
                if (chamada == 1) derrubar(http); else ligarOuRecusar(http, c, r);
            }
            case 4 -> {
                boolean ligou = c.ligar(r);
                if (ligou) pausar(Duration.ofSeconds(20));
                responderInicio(http, c, ligou);
            }
            case 5 -> responder(http, 422, erro("COM_DEFEITO"));
            case 6 -> {
                if (Instant.now().isBefore(r.primeiraChamada.plus(INDISPONIBILIDADE))) {
                    responder(http, 503, erro("INDISPONIVEL"));
                } else {
                    ligarOuRecusar(http, c, r);
                }
            }
            default -> ligarOuRecusar(http, c, r);
        }
    }

    static void ligarOuRecusar(HttpExchange http, Conector c, Recarga r) throws IOException {
        responderInicio(http, c, c.ligar(r));
    }

    static void responderInicio(HttpExchange http, Conector c, boolean ligou) throws IOException {
        if (ligou) {
            responder(http, 200, "{\"situacao\": \"CARREGANDO\"}\n");
        } else {
            responder(http, 409, "{\"erro\": \"JA_CARREGANDO\", \"recargaId\": \"%s\"}\n".formatted(c.recargaAtual()));
        }
    }

    static void parar(HttpExchange http, Conector c, String recargaId) throws IOException {
        pausar(Duration.ofMillis(150));
        if (c.desligar(recargaId)) {
            responder(http, 200, "{\"situacao\": \"LIVRE\"}\n");
        } else {
            responder(http, 409, erro("NAO_ESTA_CARREGANDO"));
        }
    }

    static void extrato(HttpExchange http) throws IOException {
        String linhas = recargas.values().stream()
                .sorted(Comparator.comparing((Recarga r) -> r.conector.id).thenComparing(r -> r.primeiraChamada))
                .map(r -> {
                    long energia = r.medidorFinalWh - r.medidorInicialWh;
                    BigDecimal valor = r.conector.tarifa.multiply(BigDecimal.valueOf(energia))
                            .divide(BigDecimal.valueOf(1000), 2, RoundingMode.HALF_UP);
                    return ("  {\"conectorId\": \"%s\", \"recargaId\": \"%s\", \"situacao\": \"%s\", \"chamadasDeInicio\": %d, "
                            + "\"energiaWh\": %d, \"valorEsperado\": \"%s\", \"leiturasPerdidas\": %d}").formatted(
                            r.conector.id, r.id, !r.ligou ? "NUNCA_LIGOU" : r.encerrada ? "ENCERRADA" : "CARREGANDO",
                            r.chamadas, energia, valor, r.leiturasPerdidas);
                })
                .collect(Collectors.joining(",\n"));
        responder(http, 200, "[\n" + linhas + "\n]\n");
    }

    static void reset(HttpExchange http) throws IOException {
        for (Conector c : conectores.values()) {
            synchronized (c) {
                if (c.atual != null) {
                    c.atual.encerrada = true;
                    c.atual = null;
                }
            }
        }
        recargas.clear();
        responder(http, 200, "{\"situacao\": \"LIVRE\"}\n");
    }

    static void token(HttpExchange http) throws IOException {
        Matcher m = Pattern.compile("tenant=(\\w+)").matcher(String.valueOf(http.getRequestURI().getQuery()));
        String tenant = m.find() ? m.group(1) : "";
        if (!TENANTS.containsKey(tenant)) {
            responder(http, 400, erro("TENANT_DEVE_SER_ACME_OU_BETA"));
            return;
        }
        long agora = Instant.now().getEpochSecond();
        String conteudo = base64("{\"alg\":\"HS256\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8)) + "."
                + base64("{\"sub\":\"motorista-1\",\"tenant_id\":\"%s\",\"iat\":%d,\"exp\":%d}"
                        .formatted(tenant, agora, agora + 3600).getBytes(StandardCharsets.UTF_8));
        responder(http, 200, conteudo + "." + assinar(conteudo));
    }

    // ---------------------------------------------------------------- utilidades

    static void responder(HttpExchange http, int status, String corpo) throws IOException {
        if (http.getRequestURI().getPath().endsWith("iniciar") || http.getRequestURI().getPath().endsWith("parar")) {
            log(http.getRequestURI().getPath() + " -> " + status + " " + corpo.strip());
        }
        byte[] bytes = corpo.getBytes(StandardCharsets.UTF_8);
        boolean json = corpo.startsWith("{") || corpo.startsWith("[");
        http.getResponseHeaders().set("Content-Type", json ? "application/json; charset=utf-8" : "text/plain; charset=utf-8");
        http.sendResponseHeaders(status, bytes.length);
        http.getResponseBody().write(bytes);
        http.close();
    }

    static void derrubar(HttpExchange http) {
        log(http.getRequestURI().getPath() + " -> conexao encerrada sem resposta");
        http.close();
    }

    static String erro(String codigo) {
        return "{\"erro\": \"" + codigo + "\"}\n";
    }

    static String campo(String json, String nome) {
        Matcher m = Pattern.compile("\"" + nome + "\"\\s*:\\s*\"([^\"]+)\"").matcher(json);
        return m.find() ? m.group(1) : "";
    }

    static String base64(byte[] bytes) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    static String assinar(String conteudo) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(SEGREDO.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return base64(mac.doFinal(conteudo.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    static String ambiente(String nome, String padrao) {
        return System.getenv().getOrDefault(nome, padrao);
    }

    static void pausar(Duration tempo) {
        try {
            Thread.sleep(tempo);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    static void log(String texto) {
        System.out.println(OffsetDateTime.now(SAO_PAULO).format(DateTimeFormatter.ofPattern("HH:mm:ss.SSS")) + " " + texto);
    }
}
