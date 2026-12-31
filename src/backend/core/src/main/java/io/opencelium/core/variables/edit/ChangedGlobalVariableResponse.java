package io.opencelium.core.variables.edit;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;

import io.opencelium.core.variables.shared.GlobalVariableInUse;
import io.opencelium.core.variables.shared.GlobalVariableResponse;

@Schema(name = "ChangedGlobalVariable", description = "The read form of the changed global variable, and the connectors"
		+ " that wait after a new value.")
record ChangedGlobalVariableResponse(@JsonUnwrapped GlobalVariableResponse variable,
		@Schema(description = "Only in the answer to a change with the field value: the connectors that use the global"
				+ " variable and that wait.")
		@JsonInclude(JsonInclude.Include.NON_NULL) @Nullable Waiting waiting) {

	@Schema(name = "WaitingConnectors", description = "The connectors that wait: a request of the connector has an"
			+ " address that is not an accepted address, or the owner of the connector cannot use a global variable of it."
			+ " Core sends no request to such an address until the owner accepts it in the connector.")
	record Waiting(
			@Schema(description = "Each connector that waits and that the OpenCelium user can read. The list is empty when"
					+ " there is none.")
			List<GlobalVariableInUse.Entry> connectors,
			@Schema(description = "The number of the other connectors that wait. The OpenCelium user has no access to"
					+ " them.")
			int hidden) {

		Waiting {
			connectors = List.copyOf(connectors);
		}

	}

}
