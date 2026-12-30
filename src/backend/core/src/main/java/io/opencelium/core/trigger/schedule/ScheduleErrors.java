package io.opencelium.core.trigger.schedule;

import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;

import io.opencelium.core.trigger.shared.FieldError;
import io.opencelium.core.trigger.shared.FieldErrorEntry;

@Schema(name = "ScheduleErrors", description = "The more field of the error invalid-schedule.")
record ScheduleErrors(@Schema(description = "Only in the error invalid-schedule: each field of the body that breaks a"
		+ " rule.") List<FieldErrorEntry> errors) {

	static ScheduleErrors of(List<FieldError> errors) {
		return new ScheduleErrors(errors.stream().map(FieldErrorEntry::of).toList());
	}

}
