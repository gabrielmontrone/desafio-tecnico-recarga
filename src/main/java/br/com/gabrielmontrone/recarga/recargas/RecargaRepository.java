package br.com.gabrielmontrone.recarga.recargas;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;

import java.util.Optional;
import java.util.UUID;

interface RecargaRepository extends JpaRepository<Recarga, UUID> {

    Optional<Recarga> findByIdAndTenantId(UUID id, String tenantId);

    // SELECT ... FOR UPDATE: quem chegar depois espera o commit de quem travou.
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<Recarga> findWithLockById(UUID id);
}