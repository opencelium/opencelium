package io.opencelium.core.connector.shared;

import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;

import io.opencelium.core.connector.variables.ConnectorReferences;
import io.opencelium.execution.node.ValueText;

@Schema(name = "ConnectorErrors", description = "The more field of the error invalid-connector.")
public record ConnectorErrors(@Schema(description = "Only in the error invalid-connector: each field of the body and"
		+ " each item of the values that breaks a rule, the fields first.") List<ConnectorError.Entry> errors) {

	public static final String REFERENCE_PROBLEMS = " invalid-reference: a text with {#global. is not a correct"
			+ " reference, for example because it has a path. unconfirmed-reference: only the default value of the"
			+ " invoker gives the reference; to confirm it, the values of the body must have the item with its text. A"
			+ " client must first show the reference and the hosts of the invoker to the OpenCelium user, because these"
			+ " hosts can get the value. global-variable-not-usable: the item cannot use the global variable, and the"
			+ " response gives no reason. The global variable is unknown, the OpenCelium user"
			+ " has no access level execute on it, it is secret, it has a workflow limit, or its value is not a text"
			+ " with 1 character or more, a number with " + ValueText.MAX_DIGITS + " digits or less, true or false. A"
			+ " protected item accepts no reference. too-many-references: the values of the connector have more than "
			+ ConnectorReferences.MAX_REFERENCES + " references.";

}
