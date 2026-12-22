package io.opencelium.core.variables.shared;

import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * The more field of the error {@code invalid-global-variable}, in the response and in the OpenAPI document.
 *
 * @param errors each field that breaks a rule
 */
@Schema(name = "GlobalVariableErrors", description = "The more field of the error invalid-global-variable.")
public record GlobalVariableErrors(@Schema(description = "Only in the error invalid-global-variable: each field of the"
		+ " body that breaks a rule.") List<Entry> errors) {

	public GlobalVariableErrors {
		errors = List.copyOf(errors);
	}

	static GlobalVariableErrors of(List<FieldError> errors) {
		return new GlobalVariableErrors(errors.stream().map(Entry::of).toList());
	}

	/**
	 * 1 field that breaks a rule. An entry never has a value of the body.
	 *
	 * @param field   the name of the field, as the body gives it
	 * @param problem the problem code
	 */
	@Schema(name = "GlobalVariableErrorEntry", description = "1 field of the body that breaks a rule. An entry never has"
			+ " a value of the body.")
	public record Entry(@Schema(description = "The name of the field, as the body gives it.") String field,
			@Schema(description = "The problem code: unknown-field, missing-field, wrong-type, outside-limits,"
					+ " control-character, wrong-form, mask-value or not-permitted.") String problem) {

		private static Entry of(FieldError error) {
			return new Entry(error.field(), error.problem().code());
		}

	}

}
