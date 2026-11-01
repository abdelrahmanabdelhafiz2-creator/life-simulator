package com.novaris.lifesimulator.security;

import java.util.UUID;

public record AuthenticatedUser(UUID id, String email, String passwordHash) {
}
