package com.novaris.lifesimulator.dto.auth;

import java.util.UUID;

public record AuthResponse(UUID userId, String email, String fullName) {
}
