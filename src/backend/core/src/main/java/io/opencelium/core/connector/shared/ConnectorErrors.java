package io.opencelium.core.connector.shared;

import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(name = "ConnectorErrors", description = "The more field of the error invalid-connector.")
public record ConnectorErrors(@Schema(description = "Only in the error invalid-connector: each field of the body and"
		+ " each item of the values that breaks a rule, the fields first.") List<ConnectorError.Entry> errors) {

}
