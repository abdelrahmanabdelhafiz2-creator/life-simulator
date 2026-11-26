package com.novaris.lifesimulator.service;

import java.net.InetAddress;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import jakarta.servlet.http.HttpServletRequest;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import com.novaris.lifesimulator.entity.AuditLog;
import com.novaris.lifesimulator.entity.User;
import com.novaris.lifesimulator.repository.AuditLogRepository;
import com.novaris.lifesimulator.repository.UserRepository;
import com.novaris.lifesimulator.security.CurrentUserService;

@Service
public class AuditLogService {

	private static final Logger log = LoggerFactory.getLogger(AuditLogService.class);

	private final AuditLogRepository repository;
	private final CurrentUserService currentUser;
	private final UserRepository userRepository;
	private final ObjectMapper objectMapper;

	public AuditLogService(AuditLogRepository repository, CurrentUserService currentUser,
			UserRepository userRepository) {
		this.repository = repository;
		this.currentUser = currentUser;
		this.userRepository = userRepository;
		this.objectMapper = new ObjectMapper();
	}

	public ObjectMapper getObjectMapper() {
		return objectMapper;
	}

	@Transactional
	public AuditLog create(String eventType, JsonNode metadata) {
		return createForUser(eventType, currentUser.requireUser(), metadata);
	}

	@Transactional
	public AuditLog createForUser(String eventType, User user) {
		return createForUser(eventType, user, objectMapper.createObjectNode());
	}

	@Transactional
	public AuditLog createForAuthentication(String eventType, Authentication authentication) {
		if (authentication == null) {
			return null;
		}
		User user = userRepository.findByEmail(authentication.getName()).orElse(null);
		if (user == null) {
			return null;
		}
		return createForUser(eventType, user);
	}

	@Transactional
	public AuditLog createAnonymous(String eventType, JsonNode metadata) {
		AuditLog audit = new AuditLog();
		audit.setUser(null);
		audit.setEventType(eventType);
		audit.setMetadata(metadata == null ? objectMapper.createObjectNode() : metadata);
		audit.setIpAddress(getClientIpAddress());
		audit.setCreatedAt(Instant.now());
		log.info("audit_event type={} userId=none", eventType);
		return repository.save(audit);
	}

	private AuditLog createForUser(String eventType, User user, JsonNode metadata) {
		AuditLog audit = new AuditLog();
		audit.setUser(user);
		audit.setEventType(eventType);
		audit.setMetadata(metadata == null ? objectMapper.createObjectNode() : metadata);
		audit.setIpAddress(getClientIpAddress());
		audit.setCreatedAt(Instant.now());
		log.info("audit_event type={} userId={}", eventType, user != null ? user.getId() : "none");
		return repository.save(audit);
	}

	@Transactional
	public AuditLog create(String eventType) {
		return create(eventType, objectMapper.createObjectNode());
	}

	@Transactional(readOnly = true)
	public List<AuditLog> getRecentLogs(int limit) {
		UUID userId = currentUser.requireUserId();
		Instant cutoff = Instant.now().minusSeconds(30L * 24 * 60 * 60);
		return repository.findByUser_IdAndCreatedAtAfterOrderByCreatedAtDesc(userId, cutoff)
				.stream().limit(limit).toList();
	}

	@Transactional(readOnly = true)
	public List<AuditLog> getLogsByType(String eventType, int limit) {
		UUID userId = currentUser.requireUserId();
		Instant cutoff = Instant.now().minusSeconds(30L * 24 * 60 * 60);
		return repository.findByUser_IdAndCreatedAtAfterOrderByCreatedAtDesc(userId, cutoff)
				.stream()
				.filter(entry -> entry.getEventType().equals(eventType))
				.limit(limit)
				.toList();
	}

	private InetAddress getClientIpAddress() {
		try {
			if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attrs) {
				HttpServletRequest req = attrs.getRequest();
				String addr = req.getRemoteAddr();
				if (addr != null && !addr.isBlank()) {
					return InetAddress.getByName(addr);
				}
			}
			return InetAddress.getLoopbackAddress();
		} catch (Exception e) {
			return null;
		}
	}
}
