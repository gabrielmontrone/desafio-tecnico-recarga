package br.com.gabrielmontrone.recarga.recargas;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

interface RecargaRepository extends JpaRepository<Recarga, UUID> {

    Optional<Recarga> findByIdAndTenantId(UUID id, String tenantId);

    // SELECT ... FOR UPDATE: quem chegar depois espera o commit de quem travou.
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<Recarga> findWithLockById(UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<Recarga> findWithLockByIdAndTenantId(UUID id, String tenantId);

    // As mais atrasadas primeiro, até 100 por vez: o resto fica para a próxima volta.
    @Query("select r.id from Recarga r where r.proximaAcaoEm <= :agora order by r.proximaAcaoEm limit 100")
    List<UUID> idsComAcaoVencida(Instant agora);

    long countByEtapaPendente(EtapaPendente etapa);

    // Em CONCLUIDA, etapaDesde é a hora em que a recarga concluiu.
    @Query("select count(r) from Recarga r where r.status = CONCLUIDA and r.reciboChave is null and r.etapaDesde < :limite")
    long recibosAtrasados(Instant limite);
}