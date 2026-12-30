package io.opencelium.core.trigger.schedule;

import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;

import io.opencelium.core.trigger.shared.FieldError;

@Schema(name = "ScheduleErrors", description = "The more field of the error invalid-schedule.")
record ScheduleErrors(@Schema(description = "Only in the error invalid-schedule: each field of the body that breaks a"
		+ " rule.") List<Entry> errors) {

	static ScheduleErrors of(List<FieldError> errors) {
		return new ScheduleErrors(errors.stream().map(Entry::of).toList());
	}

	@Schema(name = "ScheduleErrorEntry", description = "1 field of the body that breaks a rule. An entry never has a"
			+ " value of the body.")
	record Entry(@Schema(description = "The name of the field, as the body gives it.") String field,
			@Schema(description = "The problem code: unknown-field, missing-field, wrong-type or wrong-form.")
			String problem) {

		private static Entry of(FieldError error) {
			return new Entry(error.field(), error.problem().code());
		}

	}

}
