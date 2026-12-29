package io.opencelium.core.variables.use;

import java.util.List;

import org.springframework.modulith.NamedInterface;

@NamedInterface(name = "in-use", propagate = false)
public record UsingWorkflows(List<UsingWorkflow> readable, int hidden) {

	public static final UsingWorkflows NONE = new UsingWorkflows(List.of(), 0);

	public UsingWorkflows {
		readable = List.copyOf(readable);
	}

	public boolean isEmpty() {
		return readable.isEmpty() && hidden == 0;
	}

}
