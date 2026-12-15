package io.opencelium.core.connector.shared;

import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * The more field of the error {@code invalid-connector} in the OpenAPI document. The endpoints of the make and of the
 * change of the fields use the same description.
 *
 * @param errors each field and each item that breaks a rule
 */
@Schema(name = "ConnectorErrors", description = "The more field of the error invalid-connector.")
public record ConnectorErrors(@Schema(description = "Only in the error invalid-connector: each field of the body and"
		+ " each item of the values that breaks a rule, the fields first.") List<ConnectorError.Entry> errors) {

}
