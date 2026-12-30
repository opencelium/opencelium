package io.opencelium.core.trigger.shared;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(name = "TriggerFieldErrorEntry", description = "1 field of the body that breaks a rule. An entry never has a"
		+ " value of the body.")
public record FieldErrorEntry(@Schema(description = "The name of the field, as the body gives it.") String field,
		@Schema(description = "The problem code: unknown-field, missing-field, wrong-type or wrong-form.")
		String problem) {

	public static FieldErrorEntry of(FieldError error) {
		return new FieldErrorEntry(error.field(), error.problem().code());
	}

}
