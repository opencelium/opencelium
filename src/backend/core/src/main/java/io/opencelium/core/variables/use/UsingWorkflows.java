package io.opencelium.core.variables.use;

import java.util.List;

import org.springframework.modulith.NamedInterface;

/** The workflows that use a global variable, as 1 OpenCelium user sees them. */
@NamedInterface(name = "in-use", propagate = false)
public record UsingWorkflows(List<UsingWorkflow> readable, int hidden) {

	/** The result for a global variable that no workflow uses. */
	public static final UsingWorkflows NONE = new UsingWorkflows(List.of(), 0);

	public UsingWorkflows {
		readable = List.copyOf(readable);
	}

	public boolean isEmpty() {
		return readable.isEmpty() && hidden == 0;
	}

}
