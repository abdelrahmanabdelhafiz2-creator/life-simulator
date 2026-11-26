package com.novaris.lifesimulator.controller;

import java.util.List;
import java.util.UUID;

import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.novaris.lifesimulator.dto.entity.EntityDtos.EntityRequest;
import com.novaris.lifesimulator.dto.entity.EntityDtos.EntityResponse;
import com.novaris.lifesimulator.dto.entity.EntityDtos.ItemRequest;
import com.novaris.lifesimulator.dto.entity.EntityDtos.ItemResponse;
import com.novaris.lifesimulator.service.PlanningEntityService;

/** Companies and digital platforms, and their data points. Your own plan needs no entity. */
@RestController
@RequestMapping("/api/v1/entities")
public class PlanningEntityController {

	private final PlanningEntityService service;

	public PlanningEntityController(PlanningEntityService service) {
		this.service = service;
	}

	@GetMapping
	List<EntityResponse> list() {
		return service.list();
	}

	@PostMapping
	@ResponseStatus(HttpStatus.CREATED)
	EntityResponse create(@Valid @RequestBody EntityRequest request) {
		return service.create(request);
	}

	@GetMapping("/{id}")
	EntityResponse get(@PathVariable UUID id) {
		return service.get(id);
	}

	@PutMapping("/{id}")
	EntityResponse update(@PathVariable UUID id, @Valid @RequestBody EntityRequest request) {
		return service.update(id, request);
	}

	@DeleteMapping("/{id}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void delete(@PathVariable UUID id) {
		service.delete(id);
	}

	@GetMapping("/{id}/items")
	List<ItemResponse> items(@PathVariable UUID id) {
		return service.listItems(id);
	}

	@PostMapping("/{id}/items")
	@ResponseStatus(HttpStatus.CREATED)
	ItemResponse createItem(@PathVariable UUID id, @Valid @RequestBody ItemRequest request) {
		return service.createItem(id, request);
	}

	@PutMapping("/{id}/items/{itemId}")
	ItemResponse updateItem(@PathVariable UUID id, @PathVariable UUID itemId, @Valid @RequestBody ItemRequest request) {
		return service.updateItem(id, itemId, request);
	}

	@DeleteMapping("/{id}/items/{itemId}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void deleteItem(@PathVariable UUID id, @PathVariable UUID itemId) {
		service.deleteItem(id, itemId);
	}
}
