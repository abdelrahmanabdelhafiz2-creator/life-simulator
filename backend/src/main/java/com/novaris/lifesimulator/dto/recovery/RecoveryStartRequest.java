package com.novaris.lifesimulator.dto.recovery;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;

public record RecoveryStartRequest(@NotBlank @Email String accountIdentifier) {
}