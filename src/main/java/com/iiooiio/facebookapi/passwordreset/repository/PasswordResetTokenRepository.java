package com.iiooiio.facebookapi.passwordreset.repository;

import java.util.Optional;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.data.jpa.repository.JpaRepository;

import com.iiooiio.facebookapi.passwordreset.domain.PasswordResetToken;

public interface PasswordResetTokenRepository extends JpaRepository<PasswordResetToken, Long> {

    Optional<PasswordResetToken> findByTokenHash(String tokenHash);

    // 申請新 token 時，讓該會員所有未用 token 立即失效（Q-9）
    @Transactional
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update PasswordResetToken t set t.used = true where t.member.id = :memberId and t.used = false")
    int invalidateAllByMemberId(@Param("memberId") Long memberId);

    // 一次性使用 + 併發保護：受影響行數 0 代表已被他人使用（AC-15）
    @Transactional
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update PasswordResetToken t set t.used = true where t.id = :id and t.used = false")
    int markUsed(@Param("id") Long id);
}
