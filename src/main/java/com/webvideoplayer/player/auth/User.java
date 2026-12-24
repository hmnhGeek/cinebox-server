package com.webvideoplayer.player.auth;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;

/** One account. The first administrator has the id {@code local}, see {@link CurrentUser}. */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "users",
        uniqueConstraints = @UniqueConstraint(name = "uk_users_username", columnNames = "username"))
public class User {

    static final int BIO_LIMIT = 6000;

    @Id
    @Column(nullable = false, updatable = false, length = 64)
    private String id;

    /** Lower case. */
    @Column(nullable = false, length = 32)
    private String username;

    @Column(name = "display_name", nullable = false, length = 64)
    private String displayName;

    @Column(name = "password_hash", nullable = false, length = 100)
    private String passwordHash;

    /** Plain text, not a database check, so roles can be added without altering the table. */
    @Column(nullable = false, length = 16)
    private String role;

    @Column(nullable = false)
    private boolean enabled = true;

    @Column(name = "must_change_password", nullable = false)
    private boolean mustChangePassword;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "last_login_at")
    private Instant lastLoginAt;

    public Role roleValue() {
        return Role.ADMIN.name().equals(role) ? Role.ADMIN : Role.MEMBER;
    }

    /** Administrators only: a hash of the code that can replace a forgotten password. */
    @Column(name = "recovery_hash", length = 100)
    private String recoveryHash;

    /** True once the person has said they wrote the code down. */
    @Column(name = "recovery_saved")
    private Boolean recoverySaved;

    /** A few words about themselves, written by the person. Null when they have written none. */
    @Column(name = "bio", length = User.BIO_LIMIT)
    private String bio;

    public void clearRecovery() {
        recoveryHash = null;
        recoverySaved = null;
    }
}
