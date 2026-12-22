package br.com.gabrielmontrone.recarga.carregador;

import br.com.gabrielmontrone.recarga.TestcontainersConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
class CarregadorForaDeTransacaoTest {

    @Autowired CarregadorClient client;
    @Autowired TransactionTemplate transacao;

    // Uma chamada de rede com a recarga travada seguraria as leituras dela por até 5 s.
    @Test
    void chamarOCarregadorDentroDeTransacaoDaErro() {
        assertThatThrownBy(() -> transacao.executeWithoutResult(
                t -> client.consultar("ACME-01", UUID.randomUUID())))
                .isInstanceOf(IllegalTransactionStateException.class);
    }
}
