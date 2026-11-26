package com.novaris.lifesimulator.repository;

import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.novaris.lifesimulator.entity.AiUserProviderSettings;

public interface AiUserProviderSettingsRepository extends JpaRepository<AiUserProviderSettings, UUID> {
}
