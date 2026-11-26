package com.novaris.lifesimulator.service.agent;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.springframework.stereotype.Component;

import com.novaris.lifesimulator.service.agent.CapabilityContract.ToolDescriptor;

/** The allow-list of tools. A plan step whose tool is not here is refused before anything runs. */
@Component
public class ToolRegistry {

	private final Map<String, AgentTool> tools = new LinkedHashMap<>();

	public ToolRegistry(List<AgentTool> registered) {
		for (AgentTool tool : registered) {
			if (tools.putIfAbsent(tool.name(), tool) != null) {
				throw new IllegalStateException("Two tools are registered under the name " + tool.name());
			}
			if (tool.mutating()) {
				throw new IllegalStateException("Tool " + tool.name()
						+ " is mutating. Plans may only run read-only tools; data changes travel as confirmed operations.");
			}
		}
	}

	public Optional<AgentTool> find(String name) {
		return name == null ? Optional.empty() : Optional.ofNullable(tools.get(name));
	}

	public Set<String> names() {
		return tools.keySet();
	}

	public List<ToolDescriptor> descriptors() {
		List<ToolDescriptor> list = new ArrayList<>();
		for (AgentTool t : tools.values()) {
			list.add(new ToolDescriptor(t.name(), t.capability(), t.description(), t.arguments(), t.mutating()));
		}
		return list;
	}
}
