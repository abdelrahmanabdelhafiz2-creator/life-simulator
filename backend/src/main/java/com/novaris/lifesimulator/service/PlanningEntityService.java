package com.novaris.lifesimulator.service;

import java.math.BigDecimal;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.novaris.lifesimulator.dto.entity.EntityDtos.EntityRequest;
import com.novaris.lifesimulator.dto.entity.EntityDtos.EntityResponse;
import com.novaris.lifesimulator.dto.entity.EntityDtos.ItemRequest;
import com.novaris.lifesimulator.dto.entity.EntityDtos.ItemResponse;
import com.novaris.lifesimulator.entity.EntityItem;
import com.novaris.lifesimulator.entity.PlanningEntity;
import com.novaris.lifesimulator.exception.ApiException;
import com.novaris.lifesimulator.repository.EntityItemRepository;
import com.novaris.lifesimulator.repository.PlanningEntityRepository;
import com.novaris.lifesimulator.security.CurrentUserService;
import com.novaris.lifesimulator.service.simulation.DomainConfiguration;

/**
 * Companies and digital platforms the signed-in user plans for, and their items. Every lookup is filtered by the
 * authenticated user (a foreign id is a 404), and every item is validated against the rules of its kind, so the
 * deterministic engine never meets half-formed data. The Agent writes through this same service.
 */
@Service
public class PlanningEntityService {

	public static final int MAX_ENTITIES_PER_USER = 20;
	public static final int MAX_ITEMS_PER_ENTITY = 500;

	private static final Set<String> KINDS = Set.of("OBJECTIVE", "COMMITMENT", "INFLOW", "OUTFLOW", "CAPACITY", "RESERVE", "RISK");
	private static final Set<String> PRIORITIES = Set.of("HIGH", "MEDIUM", "LOW");
	private static final Set<String> STATUSES = Set.of("PLANNING", "IN_PROGRESS", "ON_HOLD", "COMPLETED");
	private static final Set<String> CERTAINTIES = Set.of("CONFIRMED", "ESTIMATE", "PREFERENCE", "ASSUMPTION");
	private static final BigDecimal MAX_MONEY = new BigDecimal("999999999999.99");

	private final PlanningEntityRepository entities;
	private final EntityItemRepository items;
	private final CurrentUserService currentUser;

	public PlanningEntityService(PlanningEntityRepository entities, EntityItemRepository items, CurrentUserService currentUser) {
		this.entities = entities;
		this.items = items;
		this.currentUser = currentUser;
	}

	/* ---------- entities ---------- */

	@Transactional(readOnly = true)
	public List<EntityResponse> list() {
		UUID userId = currentUser.requireUserId();
		return entities.findByOwnerUserIdOrderByNameAsc(userId).stream()
				.map(e -> toResponse(e, items.countByEntityIdAndOwnerUserId(e.getId(), userId))).toList();
	}

	@Transactional(readOnly = true)
	public EntityResponse get(UUID id) {
		UUID userId = currentUser.requireUserId();
		PlanningEntity e = findOwned(id, userId);
		return toResponse(e, items.countByEntityIdAndOwnerUserId(id, userId));
	}

	@Transactional
	public EntityResponse create(EntityRequest request) {
		UUID userId = currentUser.requireUserId();
		DomainConfiguration type = parseType(request.entityType());
		String name = request.name().trim();
		if (entities.countByOwnerUserId(userId) >= MAX_ENTITIES_PER_USER) {
			throw new ApiException(HttpStatus.CONFLICT, "ENTITY_LIMIT_REACHED", "You can keep at most " + MAX_ENTITIES_PER_USER + " entities.");
		}
		if (entities.existsByOwnerUserIdAndName(userId, name)) {
			throw nameTaken(name);
		}
		PlanningEntity e = new PlanningEntity();
		e.setOwnerUserId(userId);
		e.setEntityType(type.name());
		e.setName(name);
		e.setDescription(blankToNull(request.description()));
		return toResponse(entities.saveAndFlush(e), 0);
	}

	@Transactional
	public EntityResponse update(UUID id, EntityRequest request) {
		UUID userId = currentUser.requireUserId();
		PlanningEntity e = findOwned(id, userId);
		DomainConfiguration type = parseType(request.entityType());
		String name = request.name().trim();
		if (entities.existsByOwnerUserIdAndNameAndIdNot(userId, name, id)) {
			throw nameTaken(name);
		}
		e.setEntityType(type.name());
		e.setName(name);
		e.setDescription(blankToNull(request.description()));
		return toResponse(entities.saveAndFlush(e), items.countByEntityIdAndOwnerUserId(id, userId));
	}

	@Transactional
	public void delete(UUID id) {
		UUID userId = currentUser.requireUserId();
		entities.delete(findOwned(id, userId));
	}

	/* ---------- items ---------- */

	@Transactional(readOnly = true)
	public List<ItemResponse> listItems(UUID entityId) {
		UUID userId = currentUser.requireUserId();
		findOwned(entityId, userId);
		return items.findByEntityIdAndOwnerUserIdOrderByKindAscNameAsc(entityId, userId).stream().map(this::toResponse).toList();
	}

	@Transactional
	public ItemResponse createItem(UUID entityId, ItemRequest request) {
		UUID userId = currentUser.requireUserId();
		PlanningEntity entity = findOwned(entityId, userId);
		EntityItem item = new EntityItem();
		item.setEntityId(entityId);
		item.setOwnerUserId(userId);
		apply(item, request, entity, userId);
		if (items.countByEntityIdAndOwnerUserId(entityId, userId) >= MAX_ITEMS_PER_ENTITY) {
			throw new ApiException(HttpStatus.CONFLICT, "ENTITY_ITEM_LIMIT_REACHED", "An entity can hold at most " + MAX_ITEMS_PER_ENTITY + " items.");
		}
		if (items.findByEntityIdAndOwnerUserIdAndKindAndName(entityId, userId, item.getKind(), item.getName()).isPresent()) {
			throw itemExists(item);
		}
		return toResponse(items.saveAndFlush(item));
	}

	@Transactional
	public ItemResponse updateItem(UUID entityId, UUID itemId, ItemRequest request) {
		UUID userId = currentUser.requireUserId();
		PlanningEntity entity = findOwned(entityId, userId);
		EntityItem item = findItem(entityId, itemId, userId);
		apply(item, request, entity, userId);
		items.findByEntityIdAndOwnerUserIdAndKindAndName(entityId, userId, item.getKind(), item.getName())
				.filter(other -> !other.getId().equals(itemId)).ifPresent(other -> {
					throw itemExists(item);
				});
		return toResponse(items.saveAndFlush(item));
	}

	@Transactional
	public void deleteItem(UUID entityId, UUID itemId) {
		UUID userId = currentUser.requireUserId();
		findOwned(entityId, userId);
		items.delete(findItem(entityId, itemId, userId));
	}

	/** Finds an item by kind and name inside an entity the user owns (used by the Agent to detect duplicates). */
	@Transactional(readOnly = true)
	public java.util.Optional<ItemResponse> findByKindAndName(UUID entityId, String kind, String name) {
		UUID userId = currentUser.requireUserId();
		findOwned(entityId, userId);
		return items.findByEntityIdAndOwnerUserIdAndKindAndName(entityId, userId, kind.toUpperCase(Locale.ROOT), name.trim())
				.map(this::toResponse);
	}

	/* ---------- validation ---------- */

	private void apply(EntityItem item, ItemRequest r, PlanningEntity entity, UUID userId) {
		String kind = r.kind().trim().toUpperCase(Locale.ROOT);
		if (!KINDS.contains(kind)) {
			throw invalid("Kind must be one of " + KINDS + ".");
		}
		DomainConfiguration domain = DomainConfiguration.valueOf(entity.getEntityType());
		String certainty = r.certainty() == null || r.certainty().isBlank() ? "CONFIRMED" : r.certainty().trim().toUpperCase(Locale.ROOT);
		if (!CERTAINTIES.contains(certainty)) {
			throw invalid("Certainty must be one of " + CERTAINTIES + ".");
		}
		item.setKind(kind);
		item.setName(r.name().trim());
		item.setCertainty(certainty);
		item.setNotes(blankToNull(r.notes()));
		item.setAmount(null);
		item.setHours(null);
		item.setPriority(null);
		item.setStatus(null);
		item.setTargetDate(null);
		item.setProgressPercent(null);
		item.setProbability(null);
		item.setDependsOnItemId(null);
		switch (kind) {
			case "OBJECTIVE" -> {
				// Hours and cost the user did not give stay null (unknown). They are not zero: the engine reports what it
				// cannot calculate for them instead of treating them as free.
				item.setHours(r.hours() == null ? null : boundedHours(r.hours(), domain));
				item.setAmount(r.amount() == null ? null : boundedMoney(r.amount()));
				item.setPriority(oneOf(r.priority(), PRIORITIES, "MEDIUM", "Priority"));
				item.setStatus(oneOf(r.status(), STATUSES, "PLANNING", "Status"));
				item.setTargetDate(r.targetDate());
				item.setProgressPercent(PlanningCalculator.scale2(orZero(r.progressPercent())));
				if (r.dependsOnItemId() != null) {
					requireAcyclicDependency(item, r.dependsOnItemId(), userId);
					item.setDependsOnItemId(r.dependsOnItemId());
				}
			}
			case "COMMITMENT", "CAPACITY" -> {
				if (r.hours() == null) {
					throw invalid("Hours per week are required for a " + kind.toLowerCase(Locale.ROOT) + ".");
				}
				item.setHours(boundedHours(r.hours(), domain));
			}
			case "INFLOW", "OUTFLOW", "RESERVE" -> {
				if (r.amount() == null) {
					throw invalid("A monthly amount is required for " + kind.toLowerCase(Locale.ROOT) + ".");
				}
				item.setAmount(boundedMoney(r.amount()));
			}
			default -> { // RISK
				if (r.amount() == null && r.hours() == null) {
					throw invalid("A risk needs a monthly money impact, a weekly hours impact, or both.");
				}
				item.setAmount(r.amount() == null ? null : boundedMoney(r.amount()));
				item.setHours(r.hours() == null ? null : boundedHours(r.hours(), domain));
				item.setProbability(r.probability() == null ? null : r.probability().setScale(4, java.math.RoundingMode.HALF_UP));
			}
		}
	}

	private void requireAcyclicDependency(EntityItem item, UUID dependsOn, UUID userId) {
		if (dependsOn.equals(item.getId())) {
			throw invalid("An objective cannot depend on itself.");
		}
		UUID current = dependsOn;
		for (int depth = 0; depth < 200 && current != null; depth++) {
			EntityItem target = items.findById(current)
					.filter(i -> i.getOwnerUserId().equals(userId) && i.getEntityId().equals(item.getEntityId()) && "OBJECTIVE".equals(i.getKind()))
					.orElseThrow(() -> invalid("The prerequisite must be an objective of the same entity."));
			if (item.getId() != null && target.getId().equals(item.getId())) {
				throw new ApiException(HttpStatus.CONFLICT, "CIRCULAR_DEPENDENCY", "That dependency would create a cycle.");
			}
			current = target.getDependsOnItemId();
		}
	}

	private static BigDecimal boundedHours(BigDecimal value, DomainConfiguration domain) {
		BigDecimal v = PlanningCalculator.scale2(value);
		if (v.signum() < 0 || v.compareTo(domain.maxCapacity()) > 0) {
			throw invalid("Hours must be between 0 and " + domain.maxCapacity().toPlainString() + " for a " + domain.entityLabel() + ".");
		}
		return v;
	}

	private static BigDecimal boundedMoney(BigDecimal value) {
		BigDecimal v = PlanningCalculator.scale2(value);
		if (v.signum() < 0 || v.compareTo(MAX_MONEY) > 0) {
			throw invalid("Amounts must be between 0 and " + MAX_MONEY.toPlainString() + ".");
		}
		return v;
	}

	private static String oneOf(String value, Set<String> allowed, String fallback, String label) {
		if (value == null || value.isBlank()) {
			return fallback;
		}
		String v = value.trim().toUpperCase(Locale.ROOT);
		if (!allowed.contains(v)) {
			throw invalid(label + " must be one of " + allowed + ".");
		}
		return v;
	}

	private static BigDecimal orZero(BigDecimal v) {
		return v == null ? BigDecimal.ZERO : v;
	}

	private static DomainConfiguration parseType(String value) {
		try {
			DomainConfiguration type = DomainConfiguration.parse(value);
			if (type == DomainConfiguration.INDIVIDUAL) {
				throw new IllegalArgumentException("individual");
			}
			return type;
		}
		catch (IllegalArgumentException e) {
			throw invalid("Entity type must be COMPANY or PLATFORM. Your own plan needs no entity: it is your goals, schedule and budget.");
		}
	}

	/* ---------- lookups and mapping ---------- */

	private PlanningEntity findOwned(UUID id, UUID userId) {
		return entities.findByIdAndOwnerUserId(id, userId)
				.orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "ENTITY_NOT_FOUND", "Entity not found."));
	}

	private EntityItem findItem(UUID entityId, UUID itemId, UUID userId) {
		return items.findByIdAndEntityIdAndOwnerUserId(itemId, entityId, userId)
				.orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "ENTITY_ITEM_NOT_FOUND", "Item not found."));
	}

	private static ApiException invalid(String message) {
		return new ApiException(HttpStatus.BAD_REQUEST, "INVALID_ENTITY_DATA", message);
	}

	private static ApiException nameTaken(String name) {
		return new ApiException(HttpStatus.CONFLICT, "ENTITY_NAME_TAKEN", "You already have an entity named \"" + name + "\".");
	}

	private static ApiException itemExists(EntityItem item) {
		return new ApiException(HttpStatus.CONFLICT, "ENTITY_ITEM_EXISTS",
				"This entity already has a " + item.getKind().toLowerCase(Locale.ROOT) + " named \"" + item.getName() + "\".");
	}

	private static String blankToNull(String v) {
		return v == null || v.isBlank() ? null : v.trim();
	}

	private EntityResponse toResponse(PlanningEntity e, long itemCount) {
		return new EntityResponse(e.getId(), e.getEntityType(), e.getName(), e.getDescription(), itemCount, e.getCreatedAt(), e.getUpdatedAt());
	}

	private ItemResponse toResponse(EntityItem i) {
		return new ItemResponse(i.getId(), i.getEntityId(), i.getKind(), i.getName(), i.getAmount(), i.getHours(), i.getPriority(),
				i.getStatus(), i.getTargetDate(), i.getProgressPercent(), i.getProbability(), i.getDependsOnItemId(), i.getCertainty(),
				i.getNotes(), i.getCreatedAt(), i.getUpdatedAt());
	}
}
