package br.com.gabrielmontrone.recarga.recargas;

import br.com.gabrielmontrone.recarga.TestcontainersConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;

@Import (TestcontainersConfiguration.class)
@SpringBootTest
class UmaRecargaAtivaPorConectorTest {

    @Autowired
    RecargaService service;

    // Regra 1: 20 pedidos ao mesmo tempo no mesmo conector, e só um pode ser aceito.
    // Sem o índice único uk_recarga_conector_ativo, este teste falha.
    @Test
    void pedidosSimultaneosNoMesmoConectorAceitamSoUm() throws Exception {
        CountDownLatch largada = new CountDownLatch(1);
        List<Future<Boolean>> pedidos = new ArrayList<>();

        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < 20; i++) {
                pedidos.add(executor.submit(() -> {
                    largada.await();
                    try {
                        service.pedir("acme", "ACME-07");
                        return true;
                    } catch (ConectorEmUsoException e) {
                        return false;
                    }
                }));
            }
            largada.countDown();
        }

        int aceitos = 0;

        for (Future<Boolean> pedido : pedidos) {
            if (pedido.get()) {
                aceitos++;
            }
        }
        assertThat(aceitos).isEqualTo(1);
    }
}