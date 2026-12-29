package io.opencelium.core.trigger.schedule;

import java.io.IOException;
import java.io.InputStream;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.config.ApiDocs;
import io.opencelium.core.config.ApiPath;
import io.opencelium.core.config.ApiProblem;
import io.opencelium.core.trigger.cron.CronRule;

@RestController
@Tag(name = "Schedules", description = "The times at which a workflow starts by itself, as a cron rule in the time zone"
		+ " of the workflow.")
class ScheduleController {

	private static final String PREVIEW_PATH = ApiPath.PREFIX + "/schedules/preview";

	private final ScheduleService schedules;

	ScheduleController(ScheduleService schedules) {
		this.schedules = schedules;
	}

	@PostMapping(PREVIEW_PATH)
	@Operation(summary = "Preview the next times of a cron rule",
			description = "Gives the next " + ScheduleService.PREVIEWED_TIMES + " times of a cron rule in the applied time"
					+ " zone of a workflow. Core keeps nothing. The OpenCelium user needs the access level view on the"
					+ " workflow and no role. In the night of a time change, a rule with * as its hour follows the elapsed"
					+ " time. For each other rule, the clock of the time zone counts: a time that the clock jumps over"
					+ " comes at the first moment after the jump, all such times together give 1 time, and a time that the"
					+ " clock shows 2 times comes only the first time.",
			requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
					description = "The workflow key and the cron rule, at most " + BodyReader.MAX_BYTES + " bytes.",
					content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
							schema = @Schema(implementation = PreviewForm.class))))
	@ApiResponse(responseCode = "200", description = "The applied time zone of the workflow and the next times.",
			content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
					schema = @Schema(implementation = PreviewResponse.class)))
	@ApiResponse(responseCode = "400", description = "invalid-schedule: a field of the body breaks a rule. The field"
			+ " errors names each such field with a problem code: unknown-field, missing-field, wrong-type or wrong-form."
			+ " A cron rule without a time in the next 10 years, for example February 30, is wrong-form too. Without a"
			+ " workflow key in the body, core has no time zone and does not examine the cron rule."
			+ " invalid-schedule-body: the body is not exactly 1 JSON object, or an object in it has the same key 2 times,"
			+ " or it is above a limit of the JSON reader.",
			content = @Content(mediaType = ApiDocs.PROBLEM_JSON,
					schema = @Schema(allOf = { ApiProblem.class, ScheduleErrors.class })))
	@ApiResponse(responseCode = "404", description = "workflow-not-found: no workflow has the key, or the OpenCelium user"
			+ " has no access to it. This error comes before the error of another field.")
	@ApiResponse(responseCode = "413", description = "body-too-large: the body is larger than " + BodyReader.MAX_BYTES
			+ " bytes.")
	@ApiResponse(responseCode = "415", description = "unsupported-media-type: the body does not have the media type"
			+ " application/json.")
	ResponseEntity<?> preview(@AuthenticationPrincipal UserPrincipal principal,
			@Parameter(hidden = true)
			@RequestHeader(name = HttpHeaders.CONTENT_TYPE, required = false) @Nullable String mediaType,
			@Parameter(hidden = true) InputStream body) throws IOException {
		return switch (BodyReader.readRequest(mediaType, body)) {
			case BodyResult.Refused refused -> refused.error().response();
			case BodyResult.Read read -> responseOf(schedules.preview(principal, read.fields()));
		};
	}

	private static ResponseEntity<?> responseOf(PreviewResult result) {
		return switch (result) {
			case PreviewResult.Previewed previewed -> ResponseEntity.ok(PreviewResponse.of(previewed));
			case PreviewResult.Invalid invalid -> ScheduleError.INVALID_FIELDS.responseWithErrors(invalid.errors());
			case PreviewResult.WorkflowNotFound _ -> ScheduleError.WORKFLOW_NOT_FOUND.response();
		};
	}

	/// Only for the OpenAPI document: the endpoint reads the body as a map, so that it can name each incorrect field.
	@Schema(name = "SchedulePreview", description = "The body of the preview. The body has no other field.")
	record PreviewForm(
			@Schema(description = "The workflow key.", requiredMode = Schema.RequiredMode.REQUIRED) String workflow,
			@Schema(description = "The cron rule, at most " + CronRule.MAX_LENGTH + " characters. It has 6 fields: second,"
					+ " minute, hour, day of the month, month and day of the week, for example 0 30 2 * * *. A field"
					+ " accepts *, numbers, lists, ranges and steps, and the 2 day fields also accept ?. For the day of the"
					+ " month, L is the last day, L-1 to L-27 count back from it, LW is the last day from Monday to Friday,"
					+ " and 1W to 27W are the day from Monday to Friday that is nearest to this day in the same month."
					+ " For the day of the week, 1 is Monday, and 0 and 7 are Sunday. L follows a day there and is not"
					+ " correct alone: 5L is the last Friday of the month. #1 to #5 also follow a day: 5#2 is the second"
					+ " Friday of the month. The names MON to SUN and JAN to DEC are also correct, in any letter case. With"
					+ " a day of the month and a day of the week, both must agree. A short form such as @daily is not"
					+ " correct.",
					requiredMode = Schema.RequiredMode.REQUIRED) String cron) {

	}

}
