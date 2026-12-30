package io.opencelium.core.trigger.call;

import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;

import io.opencelium.core.trigger.shared.FieldError;
import io.opencelium.core.trigger.shared.FieldErrorEntry;

@Schema(name = "WebhookCallErrors", description = "The more field of the error parameters-incorrect.")
record CallErrors(@Schema(description = "Only in the error parameters-incorrect: each incorrect expected parameter. Its"
		+ " name has the part of the call and the path, for example body.$.ticket.id or query.$.count. missing-field: the"
		+ " call does not have the value, or the value is null. wrong-type: the value has another type, or its name is"
		+ " more than 1 time in the query. The name body with wrong-form: the body is above a limit for a path of a run,"
		+ " and core examined no value in it.") List<FieldErrorEntry> errors) {

	static CallErrors of(List<FieldError> errors) {
		return new CallErrors(errors.stream().map(FieldErrorEntry::of).toList());
	}

}
