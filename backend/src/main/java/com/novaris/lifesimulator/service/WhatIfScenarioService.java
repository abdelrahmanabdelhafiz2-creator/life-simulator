package com.novaris.lifesimulator.service;

import java.util.List;
import java.math.BigDecimal;
import java.util.UUID;

import jakarta.transaction.Transactional;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import com.novaris.lifesimulator.entity.ScenarioModification;
import com.novaris.lifesimulator.entity.WhatIfScenario;
import com.novaris.lifesimulator.exception.ApiException;
import com.novaris.lifesimulator.repository.ScenarioModificationRepository;
import com.novaris.lifesimulator.repository.WhatIfScenarioRepository;
import com.novaris.lifesimulator.security.CurrentUserService;

@Service
public class WhatIfScenarioService {

	private final WhatIfScenarioRepository scenarioRepository;
	private final ScenarioModificationRepository modificationRepository;
	private final CurrentUserService currentUser;

	public WhatIfScenarioService(WhatIfScenarioRepository scenarioRepository,
			ScenarioModificationRepository modificationRepository,
			CurrentUserService currentUser) {
		this.scenarioRepository = scenarioRepository;
		this.modificationRepository = modificationRepository;
		this.currentUser = currentUser;
	}

	@Transactional
	public WhatIfScenario create(String name) {
		WhatIfScenario scenario = new WhatIfScenario();
		scenario.setOwner(currentUser.requireUser());
		scenario.setName(name);
		return scenarioRepository.save(scenario);
	}

	public List<WhatIfScenario> listByOwner() {
		return scenarioRepository.findByOwner_IdOrderByUpdatedAtDesc(currentUser.requireUserId());
	}

	public WhatIfScenario get(UUID id) {
		return findOwned(id);
	}

	@Transactional
	public WhatIfScenario update(UUID id, String name) {
		WhatIfScenario scenario = findOwned(id);
		scenario.setName(name);
		return scenarioRepository.save(scenario);
	}

	@Transactional
	public void delete(UUID id) {
		scenarioRepository.delete(findOwned(id));
	}

	@Transactional
	public ScenarioModification addModification(UUID scenarioId, String fieldName, double newValue) {
		WhatIfScenario scenario = findOwned(scenarioId);
		
		ScenarioModification existing = modificationRepository.findByScenario_IdAndFieldName(scenarioId, fieldName);
		if (existing != null) {
			existing.setNumericValue(BigDecimal.valueOf(newValue));
			return modificationRepository.save(existing);
		}
		
		ScenarioModification modification = new ScenarioModification();
		modification.setScenario(scenario);
		modification.setFieldName(fieldName);
		modification.setNumericValue(BigDecimal.valueOf(newValue));
		return modificationRepository.save(modification);
	}

	public List<ScenarioModification> getModifications(UUID scenarioId) {
		findOwned(scenarioId);
		return modificationRepository.findByScenario_Id(scenarioId);
	}

	private WhatIfScenario findOwned(UUID id) {
		return scenarioRepository.findById(id)
				.filter(scenario -> scenario.getOwner().getId().equals(currentUser.requireUserId()))
				.orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "SCENARIO_NOT_FOUND", "What-If scenario not found."));
	}
}
