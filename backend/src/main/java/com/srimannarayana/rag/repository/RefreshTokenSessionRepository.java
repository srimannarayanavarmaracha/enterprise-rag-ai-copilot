package com.srimannarayana.rag.repository;

import com.srimannarayana.rag.domain.RefreshTokenSession;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import jakarta.persistence.LockModeType;

public interface RefreshTokenSessionRepository
        extends JpaRepository<RefreshTokenSession, Long> {

    @org.springframework.transaction.annotation.Transactional
    void deleteByUserAccount_Email(String email);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from RefreshTokenSession s where s.tokenHash = :tokenHash")
    Optional<RefreshTokenSession> findByTokenHashForUpdate(
            @Param("tokenHash") String tokenHash);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
        update RefreshTokenSession s
        set s.revokedAt = :revokedAt
        where s.familyId = :familyId
          and s.revokedAt is null
        """)
    int revokeActiveFamily(
            @Param("familyId") UUID familyId,
            @Param("revokedAt") Instant revokedAt);
}