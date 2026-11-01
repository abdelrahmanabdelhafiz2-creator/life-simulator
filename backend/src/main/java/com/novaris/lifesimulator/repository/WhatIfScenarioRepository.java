package com.novaris.lifesimulator.repository;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.novaris.lifesimulator.entity.WhatIfScenario;

public interface WhatIfScenarioRepository extends JpaRepository<WhatIfScenario, UUID> {

	List<WhatIfScenario> findByOwner_IdOrderByUpdatedAtDesc(UUID ownerId);
}
