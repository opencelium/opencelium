package io.opencelium.core.trigger.webhook;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(name = "WebhookParameter", description = "1 expected parameter: a value that core examines in each call of the"
		+ " webhook, before it starts a run.")
record WebhookParameter(
		@Schema(description = "The part of the call that has the value.", allowableValues = { "body", "query" },
				requiredMode = Schema.RequiredMode.REQUIRED) String in,
		@Schema(description = "The path of the value in JSONPath, for example $.ticket.id. It names exactly 1 place: it has"
				+ " no wildcard, no filter, no slice, no list and no function. For query, the path is 1 name, for example"
				+ " $.count or $['ticket.id'].", requiredMode = Schema.RequiredMode.REQUIRED) String path,
		@Schema(description = "The JSON type of the value. For query, only text, number and boolean are permitted: a value"
				+ " of the query is a text, and this text must be a JSON number for number, and true or false for boolean.",
				allowableValues = { "text", "number", "boolean", "object", "array" },
				requiredMode = Schema.RequiredMode.REQUIRED) String type,
		@Schema(description = "true when each call must have the value, and a value that is not null. With false, a call"
				+ " without the value is correct. A make without this field gives false.", defaultValue = "false")
		boolean required) {

	static WebhookParameter of(ExpectedParameter parameter) {
		return new WebhookParameter(parameter.in().text(), parameter.path(), parameter.type().text(),
				parameter.required());
	}

}
