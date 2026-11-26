package com.novaris.lifesimulator.dto.goal;

import java.util.UUID;

import jakarta.validation.constraints.NotNull;

public record GoalDependencyRequest(@NotNull UUID dependsOnGoalId) {
}

