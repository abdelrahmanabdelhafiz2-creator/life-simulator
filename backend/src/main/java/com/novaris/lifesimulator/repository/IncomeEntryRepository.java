package com.novaris.lifesimulator.repository;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.novaris.lifesimulator.entity.IncomeEntry;

public interface IncomeEntryRepository extends JpaRepository<IncomeEntry, UUID> {

	List<IncomeEntry> findByOwner_Id(UUID ownerId);
}
