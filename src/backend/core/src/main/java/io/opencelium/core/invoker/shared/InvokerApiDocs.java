package io.opencelium.core.invoker.shared;

import java.util.List;

import io.opencelium.core.invoker.model.ErrorField;
import io.swagger.v3.oas.annotations.media.Schema;

public final class InvokerApiDocs {

	public static final String MERGE_PATCH_JSON = "application/merge-patch+json";

	private InvokerApiDocs() {
	}

	@Schema(name = "InvokerForm", description = "The JSON form of an invoker: its name, description, hint, license,"
			+ " tags, config items, authentication steps, refusal rules (tooManyRequests) and operations, in the field"
			+ " names of the invoker format.",
			additionalProperties = Schema.AdditionalPropertiesValue.TRUE)
	public record InvokerForm() {

	}

	@Schema(name = "OperationForm", description = "The JSON form of 1 operation of an invoker, in the field names of"
			+ " the invoker format.", additionalProperties = Schema.AdditionalPropertiesValue.TRUE)
	public record OperationForm() {

	}

	@Schema(name = "InvokerCheckErrors", description = "The more field of the error invalid-invoker.")
	public record CheckErrors(@Schema(description = "Only in the error invalid-invoker: each error of the changed or"
			+ " the new invoker, with the JSONPath of its part in the JSON form of the full invoker.")
			List<ErrorField> errors) {

	}

}
