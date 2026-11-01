package com.novaris.lifesimulator.repository;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.novaris.lifesimulator.entity.ScheduleEvent;

public interface ScheduleEventRepository extends JpaRepository<ScheduleEvent, UUID> {

	List<ScheduleEvent> findByOwner_Id(UUID ownerId);

	List<ScheduleEvent> findByOwner_IdAndDayOfWeekOrderByStartTime(UUID ownerId, Short dayOfWeek);
}
