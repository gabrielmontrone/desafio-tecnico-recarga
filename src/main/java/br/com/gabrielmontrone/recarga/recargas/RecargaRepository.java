package br.com.gabrielmontrone.recarga.recargas;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

interface RecargaRepository extends JpaRepository<Recarga, UUID> {

    Optional<Recarga> findByIdAndTenantId(UUID id, String tenantId);
}