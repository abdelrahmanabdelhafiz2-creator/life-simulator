package com.novaris.lifesimulator.service.agent;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.springframework.stereotype.Service;

import com.novaris.lifesimulator.service.agent.CapabilityContract.CapabilityDescriptor;
import com.novaris.lifesimulator.service.agent.CapabilityContract.CapabilityId;
import com.novaris.lifesimulator.service.agent.CapabilityContract.ImplementationStatus;
import com.novaris.lifesimulator.service.agent.CapabilityContract.ToolDescriptor;

/**
 * Builds the Application Capability Contract. The declared status of a capability is lowered to UNAVAILABLE when one
 * of its tools is not registered, so the contract the Agent receives can never claim more than the running code offers.
 */
@Service
public class CapabilityContractService {

	private final ToolRegistry registry;

	public CapabilityContractService(ToolRegistry registry) {
		this.registry = registry;
	}

	public CapabilityContract contract() {
		List<CapabilityDescriptor> effective = new ArrayList<>();
		for (CapabilityDescriptor declared : CapabilityCatalog.all()) {
			effective.add(withEffectiveStatus(declared));
		}
		return new CapabilityContract(CapabilityCatalog.CONTRACT_VERSION, "Life Simulator", effective, registry.descriptors(),
				List.of("INDIVIDUAL", "COMPANY", "PLATFORM"));
	}

	public String version() {
		return CapabilityCatalog.CONTRACT_VERSION;
	}

	public Optional<CapabilityDescriptor> find(CapabilityId id) {
		return contract().capabilities().stream().filter(c -> c.id() == id).findFirst();
	}

	/** True when the capability can actually be used now (IMPLEMENTED or PARTIALLY_IMPLEMENTED with every tool registered). */
	public boolean isAvailable(CapabilityId id) {
		return find(id).map(c -> c.status() == ImplementationStatus.IMPLEMENTED || c.status() == ImplementationStatus.PARTIALLY_IMPLEMENTED)
				.orElse(false);
	}

	private CapabilityDescriptor withEffectiveStatus(CapabilityDescriptor d) {
		Set<String> registered = registry.names();
		boolean toolsPresent = registered.containsAll(d.tools());
		if (toolsPresent || d.status() == ImplementationStatus.PLANNED || d.status() == ImplementationStatus.UNAVAILABLE) {
			return d;
		}
		List<String> limits = new ArrayList<>(d.limitations());
		limits.add("A tool this capability needs is not registered, so it is unavailable.");
		return new CapabilityDescriptor(d.id(), d.name(), d.description(), d.purpose(), d.supportedEntityTypes(), d.requiredData(),
				d.optionalData(), d.tools(), d.inputStructure(), d.outputStructure(), d.validationRules(), d.executionConstraints(),
				ImplementationStatus.UNAVAILABLE, d.dependsOn(), limits);
	}

	/**
	 * The compact view the model receives: the capabilities it may use (with their tools and limits), the names of the
	 * ones it must not claim, and the registered tools. Verbose fields (input and output structures) stay in the API.
	 */
	public String promptView() {
		CapabilityContract contract = contract();
		List<Map<String, Object>> usable = new ArrayList<>();
		List<String> notAvailable = new ArrayList<>();
		for (CapabilityDescriptor c : contract.capabilities()) {
			if (c.status() == ImplementationStatus.IMPLEMENTED || c.status() == ImplementationStatus.PARTIALLY_IMPLEMENTED) {
				Map<String, Object> row = new LinkedHashMap<>();
				row.put("id", c.id());
				row.put("name", c.name());
				row.put("status", c.status());
				row.put("description", c.description());
				row.put("tools", c.tools());
				row.put("limitations", c.limitations());
				usable.add(row);
			}
			else {
				notAvailable.add(c.id() + " (" + c.status() + ")");
			}
		}
		Map<String, Object> view = new LinkedHashMap<>();
		view.put("contractVersion", contract.contractVersion());
		view.put("entityTypes", contract.entityTypes());
		view.put("capabilities", usable);
		view.put("notAvailable", notAvailable);
		return AgentJson.write(view);
	}

	public String toolsView() {
		List<Map<String, Object>> rows = new ArrayList<>();
		for (ToolDescriptor t : registry.descriptors()) {
			Map<String, Object> row = new LinkedHashMap<>();
			row.put("name", t.name());
			row.put("capability", t.capability());
			row.put("description", t.description());
			row.put("arguments", t.arguments());
			rows.add(row);
		}
		return AgentJson.write(rows);
	}
}
