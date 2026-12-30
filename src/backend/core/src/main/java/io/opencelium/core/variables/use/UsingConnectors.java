package io.opencelium.core.variables.use;

import java.util.List;

import org.springframework.modulith.NamedInterface;

@NamedInterface(name = "connectors", propagate = false)
public record UsingConnectors(List<UsingConnector> readable, int hidden) {

	public static final UsingConnectors NONE = new UsingConnectors(List.of(), 0);

	public UsingConnectors {
		readable = List.copyOf(readable);
	}

	public boolean isEmpty() {
		return readable.isEmpty() && hidden == 0;
	}

}
