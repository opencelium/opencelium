package io.opencelium.core.variables.use;

import org.springframework.modulith.NamedInterface;

@NamedInterface(name = "connectors", propagate = false)
public record UsingConnector(String key, String name) {

	/// Without the key and the name: a log line can show the text of a record.
	@Override
	public String toString() {
		return "UsingConnector[]";
	}

}
