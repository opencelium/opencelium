package io.opencelium.core.variables.shared;

import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * The 2 more fields of the error {@code global-variable-in-use}, in the response and in the OpenAPI document.
 *
 * @param workflows each workflow that stops the request and that the OpenCelium user can read
 * @param hidden    the number of the other workflows that stop the request
 */
@Schema(name = "GlobalVariableInUse", description = "The more fields of the error global-variable-in-use.")
public record GlobalVariableInUse(@Schema(description = "Only in the error global-variable-in-use: each workflow that"
		+ " uses the global variable, that stops the request and that the OpenCelium user can read.")
		List<Entry> workflows,
		@Schema(description = "Only in the error global-variable-in-use: the number of the other workflows that stop the"
				+ " request. The OpenCelium user has no access to them.") int hidden) {

	public GlobalVariableInUse {
		workflows = List.copyOf(workflows);
	}

	/**
	 * 1 workflow that uses the global variable.
	 *
	 * @param key  the workflow key
	 * @param name the workflow name
	 */
	@Schema(name = "GlobalVariableInUseEntry", description = "1 workflow that uses the global variable.")
	public record Entry(@Schema(description = "The workflow key.") String key,
			@Schema(description = "The workflow name.") String name) {

		/** Without the key and the name: Spring writes the body of an error response to the log. */
		@Override
		public String toString() {
			return "Entry[]";
		}

	}

}
