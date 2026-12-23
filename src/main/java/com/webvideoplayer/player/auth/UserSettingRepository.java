package com.webvideoplayer.player.auth;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface UserSettingRepository extends JpaRepository<UserSetting, String> {

    List<UserSetting> findByUserId(String userId);

    Optional<UserSetting> findByUserIdAndKey(String userId, String key);

    void deleteByUserId(String userId);
}
