package com.webvideoplayer.player.auth;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.UuidGenerator;

/** One person's own choice for a display setting. */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "user_settings",
        uniqueConstraints = @UniqueConstraint(name = "uk_user_settings",
                columnNames = {"user_id", "setting_key"}))
public class UserSetting {

    @Id
    @GeneratedValue
    @UuidGenerator
    @Column(nullable = false, updatable = false, length = 36)
    private String id;

    @Column(name = "user_id", nullable = false, length = 64)
    private String userId;

    @Column(name = "setting_key", nullable = false, length = 150)
    private String key;

    @Column(name = "setting_value", nullable = false, length = 500)
    private String value;

    public UserSetting(String userId, String key, String value) {
        this.userId = userId;
        this.key = key;
        this.value = value;
    }
}
