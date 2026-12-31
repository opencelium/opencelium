package io.opencelium.core.connector.shared;

import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;

import io.opencelium.core.connector.variables.FilledConnector;
import io.opencelium.execution.node.ValueText;

@Schema(name = "ConnectorErrors", description = "The more field of the error invalid-connector.")
public record ConnectorErrors(@Schema(description = "Only in the error invalid-connector: each field of the body and"
		+ " each item of the values that breaks a rule, the fields first.") List<ConnectorError.Entry> errors) {

	public static final String LIMITS_PROBLEMS = " A field of the limits is named limits, limits.maxParallelRequests,"
			+ " limits.pace, limits.pace.requests or limits.pace.seconds, or has the name of an unknown field, and has"
			+ " one of unknown-field, missing-field, wrong-type and outside-limits. limits without a field, also with"
			+ " null in each of its fields, is missing-field.";

	public static final String REFERENCE_PROBLEMS = " invalid-reference: a text with {#global. is not a correct"
			+ " reference, for example because it has a path. unconfirmed-reference: only the default value of the"
			+ " invoker gives the reference; to confirm it, the values of the body must have the item with its text. A"
			+ " client must first show the reference and the hosts of the invoker to the OpenCelium user, because these"
			+ " hosts can get the value. global-variable-not-usable: the item cannot use the global variable, and the"
			+ " response gives no reason. The global variable is unknown, the OpenCelium user"
			+ " has no access level execute on it, it has a workflow limit, or its value is not a text"
			+ " with 1 character or more, a number with " + ValueText.MAX_DIGITS + " digits or less, true or false. A"
			+ " public item accepts no secret global variable. A protected item accepts only 1 reference to a secret"
			+ " global variable, without other text. too-many-references: the values of the connector have more than "
			+ FilledConnector.MAX_REFERENCES + " references. An item with a secret global variable can have 1 or more of"
			+ " the next 3 problem codes. Core examines their rules at each request, also when the body has no value."
			+ " no-tls-certificate-check: the connector does not check the TLS certificate of the external system."
			+ " http-behind-own-proxy: the proxy has the mode own, and an accepted address has the scheme http."
			+ " address-not-of-secret: an accepted address of the connector is not an address of the secret global"
			+ " variable.";

}
