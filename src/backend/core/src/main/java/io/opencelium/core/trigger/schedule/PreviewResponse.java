package io.opencelium.core.trigger.schedule;

import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(name = "SchedulePreviewTimes", description = "The next times of a cron rule for a workflow.")
record PreviewResponse(
		@Schema(description = PreviewResponse.TIME_ZONE_TEXT) String timeZone,
		@Schema(description = "The next " + ScheduleService.PREVIEWED_TIMES + " times in ISO 8601 and in UTC, the"
				+ " earliest first, for example 2030-01-03T01:30:00Z. The list is shorter when the cron rule has fewer"
				+ " times in the next 10 years.") List<String> nextTimes) {

	static final String TIME_ZONE_TEXT = "The applied time zone of the workflow: its own choice, else the time zone of"
			+ " the tenant, else the time zone of the host of core. The time zone of a host can be only an offset, for"
			+ " example GMT+01:00.";

	static PreviewResponse of(PreviewResult.Previewed preview) {
		return new PreviewResponse(preview.timeZone(), preview.nextTimes().stream().map(Object::toString).toList());
	}

}
