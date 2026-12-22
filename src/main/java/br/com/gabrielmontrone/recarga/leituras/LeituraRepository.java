package br.com.gabrielmontrone.recarga.leituras;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.Optional;
import java.util.UUID;

interface LeituraRepository extends JpaRepository<Leitura, UUID> {

    Optional<Leitura> findByRecargaIdAndSequencia(UUID recargaId, int sequencia);

    Optional<Leitura> findByRecargaIdAndUltimaTrue(UUID recargaId);

    boolean existsByRecargaIdAndUltimaTrue(UUID recargaId);

    // O medidor só sobe. Compara pela sequência, não pela chegada, porque as leituras vêm fora de ordem.
    // Mesma sequência com outro leituraId também é conflito: duas leituras 0 deixariam o valor ambíguo.
    @Query("""
            select count(l) > 0 from Leitura l
            where l.recargaId = :recargaId
              and (l.sequencia = :sequencia
                   or (l.sequencia < :sequencia and l.medidorWh > :medidorWh)
                   or (l.sequencia > :sequencia and l.medidorWh < :medidorWh))
            """)
    boolean existeConflito(UUID recargaId, int sequencia, long medidorWh);
}
