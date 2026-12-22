package com.webvideoplayer.player.auth;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;

public interface UserSessionRepository extends JpaRepository<UserSession, String> {

    @Transactional
    void deleteByUserId(String userId);

    @Transactional
    void deleteByExpiresAtBefore(Instant moment);
}
