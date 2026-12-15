package io.opencelium.core.invoker.shared;

import java.util.List;

import io.opencelium.core.invoker.model.ErrorField;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * The forms of the invoker bodies in the API documentation that 2 or more invoker endpoints share. No endpoint returns
 * these types: the endpoints read and write the JSON form of an invoker as a map, and these types only describe it.
 */
public final class InvokerApiDocs {

	/** The media type of a JSON merge patch. */
	public static final String MERGE_PATCH_JSON = "application/merge-patch+json";

	private InvokerApiDocs() {
	}

	/** The JSON form of an invoker. */
	@Schema(name = "InvokerForm", description = "The JSON form of an invoker: its name, description, hint, license,"
			+ " tags, config items, authentication steps and operations, in the field names of the invoker format.",
			additionalProperties = Schema.AdditionalPropertiesValue.TRUE)
	public record InvokerForm() {

	}

	/** The JSON form of 1 operation of an invoker. */
	@Schema(name = "OperationForm", description = "The JSON form of 1 operation of an invoker, in the field names of"
			+ " the invoker format.", additionalProperties = Schema.AdditionalPropertiesValue.TRUE)
	public record OperationForm() {

	}

	/**
	 * The more field of the error {@code invalid-invoker}.
	 *
	 * @param errors each error of the check of the changed or the new invoker
	 */
	@Schema(name = "InvokerCheckErrors", description = "The more field of the error invalid-invoker.")
	public record CheckErrors(@Schema(description = "Only in the error invalid-invoker: each error of the changed or"
			+ " the new invoker, with the JSONPath of its part in the JSON form of the full invoker.")
			List<ErrorField> errors) {

	}

}
