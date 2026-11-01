package com.novaris.lifesimulator.service;

import java.net.InetAddress;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.security.core.Authentication;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.novaris.lifesimulator.entity.AuditLog;
import com.novaris.lifesimulator.entity.User;
import com.novaris.lifesimulator.repository.AuditLogRepository;
import com.novaris.lifesimulator.repository.UserRepository;
import com.novaris.lifesimulator.security.CurrentUserService;

@Service
public class AuditLogService {

	private final AuditLogRepository repository;
	private final CurrentUserService currentUser;
	private final UserRepository userRepository;
	private final ObjectMapper objectMapper;

	public AuditLogService(AuditLogRepository repository, CurrentUserService currentUser,
			UserRepository userRepository, ObjectMapper objectMapper) {
		this.repository = repository;
		this.currentUser = currentUser;
		this.userRepository = userRepository;
		this.objectMapper = objectMapper;
	}

	public ObjectMapper getObjectMapper() {
		return objectMapper;
	}

	public AuditLog create(String eventType, JsonNode metadata) {
		return createForUser(eventType, currentUser.requireUser(), metadata);
	}

	public AuditLog createForUser(String eventType, User user) {
		return createForUser(eventType, user, objectMapper.createObjectNode());
	}

	public AuditLog createForAuthentication(String eventType, Authentication authentication) {
		User user = userRepository.findByEmail(authentication.getName()).orElse(null);
		if (user == null) {
			return null;
		}
		return createForUser(eventType, user);
	}

	private AuditLog createForUser(String eventType, User user, JsonNode metadata) {
		AuditLog log = new AuditLog();
		log.setUser(user);
		log.setEventType(eventType);
		log.setMetadata(metadata);
		log.setIpAddress(getClientIpAddress());
		log.setCreatedAt(Instant.now());
		return repository.save(log);
	}

	public AuditLog create(String eventType) {
		return create(eventType, objectMapper.createObjectNode());
	}

	public List<AuditLog> getRecentLogs(int limit) {
		UUID userId = currentUser.requireUserId();
		Instant cutoff = Instant.now().minusSeconds(30 * 24 * 60 * 60); // Last 30 days
		return repository.findByUser_IdAndCreatedAtAfterOrderByCreatedAtDesc(userId, cutoff)
				.stream().limit(limit).toList();
	}

	public List<AuditLog> getLogsByType(String eventType, int limit) {
		UUID userId = currentUser.requireUserId();
		Instant cutoff = Instant.now().minusSeconds(30 * 24 * 60 * 60); // Last 30 days
		return repository.findByUser_IdAndCreatedAtAfterOrderByCreatedAtDesc(userId, cutoff)
				.stream()
				.filter(log -> log.getEventType().equals(eventType))
				.limit(limit)
				.toList();
	}

	private InetAddress getClientIpAddress() {
		// In a real application, this would extract from request context
		// For now, return localhost as a placeholder
		try {
			return InetAddress.getLocalHost();
		} catch (Exception e) {
			return null;
		}
	}
}