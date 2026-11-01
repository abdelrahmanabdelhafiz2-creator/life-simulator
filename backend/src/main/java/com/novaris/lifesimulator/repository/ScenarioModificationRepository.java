package com.novaris.lifesimulator.repository;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.novaris.lifesimulator.entity.ScenarioModification;

public interface ScenarioModificationRepository extends JpaRepository<ScenarioModification, UUID> {

	List<ScenarioModification> findByScenario_Id(UUID scenarioId);

	ScenarioModification findByScenario_IdAndFieldName(UUID scenarioId, String fieldName);
}
