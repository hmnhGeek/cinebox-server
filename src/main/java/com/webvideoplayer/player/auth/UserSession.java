package com.webvideoplayer.player.auth;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.Instant;

/** One signed-in browser. Only a hash of its token is kept. */
@Getter
@NoArgsConstructor
@AllArgsConstructor
@Entity
@Table(name = "user_sessions", indexes = @Index(name = "idx_user_sessions_user", columnList = "user_id"))
public class UserSession {

    @Id
    @Column(name = "token_hash", nullable = false, length = 64)
    private String tokenHash;

    @Column(name = "user_id", nullable = false, length = 64)
    private String userId;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    /** Whether "keep me signed in" was chosen, so a new password does not change the choice. */
    @Column(name = "remembered")
    private Boolean remembered;
}
