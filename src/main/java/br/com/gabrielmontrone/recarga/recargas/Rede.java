package br.com.gabrielmontrone.recarga.recargas;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.Optional;

enum Rede {
    ACME("1.89"), BETA("2.35");

    private final BigDecimal tarifa;

    // Recebe texto porque new BigDecimal(1.89) herdaria a imprecisão do double.
    Rede(String tarifa) {
        this.tarifa = new BigDecimal(tarifa);
    }

    BigDecimal tarifa() {
        return tarifa;
    }

    boolean temConector(String conectorId) {
        return conectorId.matches(name() + "-(0[1-9]|1[0-9]|20)");
    }

    // Acha o rede pelo tenant_id do JWT.
    static Optional<Rede> doTenant(String tenantId) {
        // Percorre ACME e BETA, ficando só a de mesmo nome.
        return Arrays.stream(values())                                    
                .filter(rede -> rede.name().equalsIgnoreCase(tenantId))     
                .findFirst();
    }
}