package io.opencelium.core.variables.shared;

import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(name = "GlobalVariableInUse", description = "The more fields of the error global-variable-in-use.")
public record GlobalVariableInUse(@Schema(description = "Only in the error global-variable-in-use: each workflow that"
		+ " uses the global variable, that stops the request and that the OpenCelium user can read. The list"
		+ " is empty when there is none.")
		List<Entry> workflows,
		@Schema(description = "Only in the error global-variable-in-use: each connector that uses the global variable and"
				+ " that the OpenCelium user can read. The list is empty when there is none.")
		List<Entry> connectors,
		@Schema(description = "Only in the error global-variable-in-use: the number of the other workflows and the other"
				+ " connectors that stop the request, together. The OpenCelium user has no access to them.")
		int hidden) {

	public GlobalVariableInUse {
		workflows = List.copyOf(workflows);
		connectors = List.copyOf(connectors);
	}

	@Schema(name = "GlobalVariableInUseEntry", description = "1 workflow or 1 connector that uses the global"
			+ " variable.")
	public record Entry(@Schema(description = "The workflow key or the connector key.") String key,
			@Schema(description = "The name of the workflow or of the connector.") String name) {

		/** Without the key and the name: Spring writes the body of an error response to the log. */
		@Override
		public String toString() {
			return "Entry[]";
		}

	}

}
