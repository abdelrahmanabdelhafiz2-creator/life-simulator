package com.novaris.lifesimulator.dto.scenario;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record ScenarioRequest(@NotBlank @Size(max = 200) String name) {
}
