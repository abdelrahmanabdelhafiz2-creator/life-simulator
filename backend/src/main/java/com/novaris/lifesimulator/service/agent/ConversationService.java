package com.novaris.lifesimulator.service.agent;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.novaris.lifesimulator.dto.agent.AgentDtos.ConversationDetail;
import com.novaris.lifesimulator.dto.agent.AgentDtos.ConversationResponse;
import com.novaris.lifesimulator.dto.agent.AgentDtos.MessageView;
import com.novaris.lifesimulator.dto.agent.AgentDtos.MissingInfo;
import com.novaris.lifesimulator.dto.agent.AgentDtos.OperationView;
import com.novaris.lifesimulator.entity.AgentConversation;
import com.novaris.lifesimulator.entity.AgentMessage;
import com.novaris.lifesimulator.entity.AgentOperation;
import com.novaris.lifesimulator.exception.ApiException;
import com.novaris.lifesimulator.repository.AgentConversationRepository;
import com.novaris.lifesimulator.repository.AgentMessageRepository;
import com.novaris.lifesimulator.repository.AgentOperationRepository;
import com.novaris.lifesimulator.repository.ExtractionRunRepository;
import com.novaris.lifesimulator.repository.PlanningEntityRepository;
import com.novaris.lifesimulator.security.CurrentUserService;

import tools.jackson.databind.JsonNode;

/**
 * Conversations are private to the account that started them: every lookup filters by the authenticated user, and a
 * foreign id is a 404. A conversation is bound to one subject (the user's own plan or one of their entities) when it
 * is created, and the entity is checked for ownership at that moment.
 */
@Service
public class ConversationService {

	public static final int MAX_CONVERSATIONS_LISTED = 50;
	public static final int MAX_MESSAGES_PER_CONVERSATION = 500;

	private final AgentConversationRepository conversations;
	private final AgentMessageRepository messages;
	private final AgentOperationRepository operations;
	private final PlanningEntityRepository entities;
	private final CurrentUserService currentUser;
	private final ExtractionRunRepository extractionRuns;
	private final MasterPromptManager prompts;

	public ConversationService(AgentConversationRepository conversations, AgentMessageRepository messages,
			AgentOperationRepository operations, PlanningEntityRepository entities, CurrentUserService currentUser,
			ExtractionRunRepository extractionRuns, MasterPromptManager prompts) {
		this.conversations = conversations;
		this.messages = messages;
		this.operations = operations;
		this.entities = entities;
		this.currentUser = currentUser;
		this.extractionRuns = extractionRuns;
		this.prompts = prompts;
	}

	@Transactional
	public ConversationResponse create(UUID entityId, String title) {
		UUID userId = currentUser.requireUserId();
		if (entityId != null && entities.findByIdAndOwnerUserId(entityId, userId).isEmpty()) {
			throw new ApiException(HttpStatus.NOT_FOUND, "ENTITY_NOT_FOUND", "Entity not found.");
		}
		AgentConversation c = new AgentConversation();
		c.setOwnerUserId(userId);
		c.setEntityId(entityId);
		c.setTitle(title == null || title.isBlank() ? "New conversation" : title.trim());
		// The initialisation of the conversation: it starts under the current Master Prompt (version and exact text fingerprint).
		// No model is called to open it. The provider keeps nothing between requests, so the first turn sends the full Master
		// Prompt and every later turn sends its core layer with the authoritative record (see MasterPromptManager.Layer).
		c.setMasterPromptVersion(prompts.version());
		c.setMasterPromptFingerprint(prompts.fingerprint());
		c.setInitializedAt(java.time.Instant.now());
		return toResponse(conversations.saveAndFlush(c), 0);
	}

	@Transactional(readOnly = true)
	public List<ConversationResponse> list() {
		UUID userId = currentUser.requireUserId();
		return conversations.findByOwnerUserIdOrderByUpdatedAtDesc(userId, PageRequest.of(0, MAX_CONVERSATIONS_LISTED)).stream()
				.map(c -> toResponse(c, messages.countByConversationIdAndOwnerUserId(c.getId(), userId))).toList();
	}

	@Transactional(readOnly = true)
	public AgentConversation requireOwned(UUID conversationId) {
		UUID userId = currentUser.requireUserId();
		return conversations.findByIdAndOwnerUserId(conversationId, userId)
				.orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "CONVERSATION_NOT_FOUND", "Conversation not found."));
	}

	@Transactional(readOnly = true)
	public ConversationDetail detail(UUID conversationId) {
		UUID userId = currentUser.requireUserId();
		AgentConversation c = requireOwned(conversationId);
		List<AgentMessage> all = messages.findByConversationIdAndOwnerUserIdOrderByCreatedAtAsc(conversationId, userId);
		List<AgentOperation> ops = operations.findByConversationIdAndOwnerUserIdOrderByCreatedAtAsc(conversationId, userId);
		java.util.Map<UUID, com.novaris.lifesimulator.dto.agent.AgentDtos.ExtractionView> extractions = new java.util.HashMap<>();
		for (com.novaris.lifesimulator.entity.ExtractionRun r : extractionRuns.findByConversationIdAndOwnerUserIdOrderByCreatedAtAsc(conversationId, userId)) {
			extractions.put(r.getMessageId(), ExtractionViews.of(r));
		}
		List<MessageView> views = new ArrayList<>();
		for (AgentMessage m : all) {
			views.add(toView(m, ops, extractions.get(m.getId())));
		}
		List<OperationView> pending = ops.stream().filter(o -> "PENDING_CONFIRMATION".equals(o.getStatus())).map(OperationService::toView).toList();
		return new ConversationDetail(toResponse(c, all.size()), views, pending);
	}

	@Transactional
	public void delete(UUID conversationId) {
		AgentConversation c = requireOwned(conversationId);
		conversations.delete(c);
	}

	/** The {@code limit} messages up to and including {@code messageId}, oldest first: what a reader of that message had in front of it. */
	@Transactional(readOnly = true)
	public List<AgentMessage> upTo(UUID conversationId, UUID messageId, int limit) {
		UUID userId = currentUser.requireUserId();
		requireOwned(conversationId);
		List<AgentMessage> all = messages.findByConversationIdAndOwnerUserIdOrderByCreatedAtAsc(conversationId, userId);
		int index = -1;
		for (int i = 0; i < all.size(); i++) {
			if (all.get(i).getId().equals(messageId)) {
				index = i;
				break;
			}
		}
		if (index < 0) {
			throw new ApiException(HttpStatus.NOT_FOUND, "MESSAGE_NOT_FOUND", "Message not found.");
		}
		return new ArrayList<>(all.subList(Math.max(0, index + 1 - limit), index + 1));
	}

	/** The newest {@code limit} messages in chronological order. */
	@Transactional(readOnly = true)
	public List<AgentMessage> recent(UUID conversationId, int limit) {
		UUID userId = currentUser.requireUserId();
		requireOwned(conversationId);
		List<AgentMessage> newestFirst = new ArrayList<>(
				messages.findByConversationIdAndOwnerUserIdOrderByCreatedAtDesc(conversationId, userId, PageRequest.of(0, limit)));
		java.util.Collections.reverse(newestFirst);
		return newestFirst;
	}

	@Transactional
	public AgentMessage append(UUID conversationId, String role, String content, String metadataJson) {
		UUID userId = currentUser.requireUserId();
		AgentConversation c = requireOwned(conversationId);
		if (messages.countByConversationIdAndOwnerUserId(conversationId, userId) >= MAX_MESSAGES_PER_CONVERSATION) {
			throw new ApiException(HttpStatus.CONFLICT, "CONVERSATION_FULL", "This conversation is full. Start a new one.");
		}
		AgentMessage m = new AgentMessage();
		m.setConversationId(conversationId);
		m.setOwnerUserId(userId);
		m.setRole(role);
		m.setContent(content);
		m.setMetadata(metadataJson);
		AgentMessage saved = messages.saveAndFlush(m);
		if ("USER".equals(role) && "New conversation".equals(c.getTitle())) {
			String text = content.replaceAll("\\s+", " ").trim();
			c.setTitle(text.length() > 60 ? text.substring(0, 57) + "..." : text);
		}
		c.setUpdatedAt(java.time.Instant.now());
		conversations.save(c);
		return saved;
	}

	private MessageView toView(AgentMessage m, List<AgentOperation> ops, com.novaris.lifesimulator.dto.agent.AgentDtos.ExtractionView extraction) {
		List<OperationView> opViews = new ArrayList<>();
		List<MissingInfo> questions = new ArrayList<>();
		if (m.getMetadata() != null) {
			try {
				JsonNode meta = AgentJson.MAPPER.readTree(m.getMetadata());
				for (JsonNode id : meta.path("operationIds")) {
					ops.stream().filter(o -> o.getId().toString().equals(id.asString())).findFirst()
							.ifPresent(o -> opViews.add(OperationService.toView(o)));
				}
				for (JsonNode q : meta.path("questions")) {
					questions.add(new MissingInfo(q.path("field").asString(""), q.path("severity").asString("OPTIONAL"), q.path("question").asString("")));
				}
			}
			catch (RuntimeException ignored) {
				// metadata is informational; a malformed value must not hide the message itself
			}
		}
		return new MessageView(m.getId(), m.getRole(), m.getContent(), m.getCreatedAt(), opViews, questions, extraction);
	}

	private ConversationResponse toResponse(AgentConversation c, long messageCount) {
		return new ConversationResponse(c.getId(), c.getEntityId(), c.getTitle(), c.getCreatedAt(), c.getUpdatedAt(), messageCount, c.getMasterPromptVersion());
	}
}
