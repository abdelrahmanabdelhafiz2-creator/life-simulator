package com.novaris.lifesimulator.repository;

import org.springframework.data.jpa.repository.JpaRepository;

import com.novaris.lifesimulator.entity.AiSystemSettings;

public interface AiSystemSettingsRepository extends JpaRepository<AiSystemSettings, Short> {
}
