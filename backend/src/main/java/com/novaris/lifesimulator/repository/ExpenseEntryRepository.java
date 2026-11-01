package com.novaris.lifesimulator.repository;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.novaris.lifesimulator.entity.ExpenseEntry;

public interface ExpenseEntryRepository extends JpaRepository<ExpenseEntry, UUID> {

	List<ExpenseEntry> findByOwner_Id(UUID ownerId);
}
