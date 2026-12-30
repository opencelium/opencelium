package io.opencelium.core.trigger.schedule;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;

import io.swagger.v3.oas.annotations.Hidden;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.authz.TenantAdminOnly;
import io.opencelium.core.config.ApiDocs;
import io.opencelium.core.config.ApiPath;
import io.opencelium.core.config.ApiProblem;
import io.opencelium.core.trigger.cron.CronRule;
import io.opencelium.core.trigger.shared.BodyReader;
import io.opencelium.core.trigger.shared.BodyResult;
import io.opencelium.core.trigger.shared.FieldRules;

@RestController
@Tag(name = "Schedules", description = "The times at which a workflow starts by itself, as a cron rule in the time zone"
		+ " of the workflow.")
class ScheduleController {

	private static final String PATH = ApiPath.PREFIX + "/schedules";

	private static final String ALL_SCHEDULES = "all=true";

	private static final String INVALID_BODY_TEXT = " invalid-schedule-body: the body is not exactly 1 JSON object, or an"
			+ " object in it has the same key 2 times, or it is above a limit of the JSON reader.";

	private static final String WORKFLOW_NOT_FOUND_TEXT = "workflow-not-found: no workflow has the key, or the OpenCelium"
			+ " user has no access to it. This error comes before the error of another field.";

	private static final String SCHEDULE_NOT_FOUND_TEXT = "schedule-not-found: no schedule has the key, the OpenCelium user"
			+ " has no access to the workflow of the schedule, or the workflow is deleted.";

	private static final String ACCESS_DENIED_TEXT = "access-denied: the OpenCelium user has an access level below edit"
			+ " on the workflow. Also for a locked OpenCelium user, and for a tenant admin who is not the owner of the"
			+ " workflow and who lost the role ADMIN after its login.";

	private static final String FIELD_ERROR_TEXT = "invalid-schedule: a field of the body breaks a rule. The field errors"
			+ " names each such field with a problem code: unknown-field, missing-field, wrong-type or wrong-form.";

	private static final String BEFORE_A_FIELD_TEXT = " This error comes before the error of a field.";

	private static final String LIST_NOT_FOUND_TEXT = "schedule-not-found: no schedule has a key of the list, the"
			+ " OpenCelium user has no access to the workflow of a schedule of the list, or the workflow is deleted. The"
			+ " field keys names these keys. This error comes before each other error, except for the field keys, the"
			+ " form of the body and a locked OpenCelium user.";

	private static final String LIST_ACCESS_DENIED_TEXT = "access-denied: the OpenCelium user has an access level below"
			+ " edit on the workflow of a schedule of the list. The field keys names these schedules. Also for a locked"
			+ " OpenCelium user, and for a tenant admin who is not the owner of each workflow and who lost the role ADMIN"
			+ " after its login: then the response has no field keys." + BEFORE_A_FIELD_TEXT;

	private static final String KEYS_TEXT = "The schedule keys, 1 to " + ScheduleKeys.MAX_KEYS + " different ones. A key"
			+ " that the body names 2 times counts 1 time.";

	private static final String BODY_TOO_LARGE_TEXT = "body-too-large: the body is larger than " + BodyReader.MAX_BYTES
			+ " bytes.";

	private static final String MEDIA_TYPE_TEXT = "unsupported-media-type: the body does not have the media type"
			+ " application/json.";

	private static final String CRON_TEXT = "The cron rule, at most " + CronRule.MAX_LENGTH + " characters. It has 6"
			+ " fields: second, minute, hour, day of the month, month and day of the week, for example 0 30 2 * * *. A"
			+ " field accepts *, numbers, lists, ranges and steps, and the 2 day fields also accept ?. For the day of the"
			+ " month, L is the last day, L-1 to L-27 count back from it, LW is the last day from Monday to Friday, and"
			+ " 1W to 27W are the day from Monday to Friday that is nearest to this day in the same month. For the day of"
			+ " the week, 1 is Monday, and 0 and 7 are Sunday. L follows a day there and is not correct alone: 5L is the"
			+ " last Friday of the month. #1 to #5 also follow a day: 5#2 is the second Friday of the month. The names"
			+ " MON to SUN and JAN to DEC are also correct, in any letter case. With a day of the month and a day of the"
			+ " week, both must agree. A short form such as @daily is not correct.";

	private final ScheduleService schedules;

	ScheduleController(ScheduleService schedules) {
		this.schedules = schedules;
	}

	@PostMapping(PATH)
	@Operation(summary = "Make a schedule",
			description = "Makes a schedule of 1 workflow and gives its read form. The OpenCelium user needs the access"
					+ " level edit on the workflow and no role. A workflow can have many schedules, and 2 schedules can have"
					+ " the same name. The next time of a schedule that is on comes from its cron rule in the applied time"
					+ " zone of the workflow. A request with an error keeps nothing. A sender that was deleted after its"
					+ " login gets the answer to a request without a valid token.",
			requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
					description = "The schedule, at most " + BodyReader.MAX_BYTES + " bytes.",
					content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
							schema = @Schema(implementation = MakeForm.class))))
	@ApiResponse(responseCode = "201", description = "The read form of the new schedule.",
			content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
					schema = @Schema(implementation = ScheduleResponse.class)))
	@ApiResponse(responseCode = "400", description = "invalid-schedule: a field of the body breaks a rule. The field"
			+ " errors names each such field with a problem code: unknown-field, missing-field, wrong-type or wrong-form."
			+ " A cron rule without a time in the next 10 years, for example February 30, is wrong-form too, also for a"
			+ " schedule that is off. Without a workflow key in the body, core has no time zone and does not examine the"
			+ " cron rule." + INVALID_BODY_TEXT,
			content = @Content(mediaType = ApiDocs.PROBLEM_JSON,
					schema = @Schema(allOf = { ApiProblem.class, ScheduleErrors.class })))
	@ApiResponse(responseCode = "403", description = ACCESS_DENIED_TEXT + " This error comes before the error of another"
			+ " field.")
	@ApiResponse(responseCode = "404", description = WORKFLOW_NOT_FOUND_TEXT)
	@ApiResponse(responseCode = "413", description = BODY_TOO_LARGE_TEXT)
	@ApiResponse(responseCode = "415", description = MEDIA_TYPE_TEXT)
	ResponseEntity<?> make(@AuthenticationPrincipal UserPrincipal principal,
			@Parameter(hidden = true)
			@RequestHeader(name = HttpHeaders.CONTENT_TYPE, required = false) @Nullable String mediaType,
			@Parameter(hidden = true) InputStream body) throws IOException {
		return switch (BodyReader.readRequest(mediaType, body)) {
			case BodyResult.Refused refused -> ScheduleError.of(refused.problem()).response();
			case BodyResult.Read read -> responseOf(schedules.make(principal, read.fields()));
		};
	}

	@GetMapping(PATH + "/{key}")
	@Operation(summary = "Read a schedule",
			description = "Gives the read form of the schedule to each OpenCelium user with the access level view or higher"
					+ " on its workflow. The OpenCelium user needs no role. The workflow name, the time zone, the access"
					+ " level and the state of the last run are those at the time of the read.")
	@ApiResponse(responseCode = "200", description = "The read form of the schedule.",
			content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
					schema = @Schema(implementation = ScheduleResponse.class)))
	@ApiResponse(responseCode = "404", description = SCHEDULE_NOT_FOUND_TEXT)
	ResponseEntity<?> read(@AuthenticationPrincipal UserPrincipal principal,
			@Parameter(description = "The schedule key.") @PathVariable String key) {
		return schedules.read(principal, key)
			.<ResponseEntity<?>>map(found -> ResponseEntity.ok(ScheduleResponse.of(found)))
			.orElseGet(ScheduleError.SCHEDULE_NOT_FOUND::response);
	}

	@PatchMapping(PATH + "/{key}")
	@Operation(summary = "Change a schedule",
			description = "Changes the name, the cron rule or the switch of the schedule, and gives its read form. A field"
					+ " that the body does not have, or that is null, stays as it is. The OpenCelium user needs the access"
					+ " level edit on the workflow of the schedule and no role. After a changed cron rule or a changed"
					+ " switch, a schedule that is on gets its next time after now, in the applied time zone of the workflow."
					+ " Each of these 2 changes also sets the count of the skipped starts back to 0. A cron rule or a switch"
					+ " with the stored value is no change, and the next time and the count stay. A schedule that is on again"
					+ " starts no run for the times in between. The request has no header If-Match, and the last change"
					+ " applies. A run that waits or is open continues without a change. A request with an error changes"
					+ " nothing. A sender that was deleted after its login gets the answer to a request without a valid"
					+ " token.",
			requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
					description = "The fields to change, at most " + BodyReader.MAX_BYTES + " bytes.",
					content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
							schema = @Schema(implementation = ChangeForm.class))))
	@ApiResponse(responseCode = "200", description = "The read form of the schedule after the change.",
			content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
					schema = @Schema(implementation = ScheduleResponse.class)))
	@ApiResponse(responseCode = "400", description = FIELD_ERROR_TEXT + " A cron rule without a time in the next 10 years,"
			+ " for example February 30, is wrong-form too, also for a schedule that is off. The workflow of a schedule"
			+ " cannot change, so the field workflow is an unknown-field." + INVALID_BODY_TEXT,
			content = @Content(mediaType = ApiDocs.PROBLEM_JSON,
					schema = @Schema(allOf = { ApiProblem.class, ScheduleErrors.class })))
	@ApiResponse(responseCode = "403", description = ACCESS_DENIED_TEXT + BEFORE_A_FIELD_TEXT)
	@ApiResponse(responseCode = "404", description = SCHEDULE_NOT_FOUND_TEXT + BEFORE_A_FIELD_TEXT)
	@ApiResponse(responseCode = "413", description = BODY_TOO_LARGE_TEXT)
	@ApiResponse(responseCode = "415", description = MEDIA_TYPE_TEXT)
	ResponseEntity<?> change(@AuthenticationPrincipal UserPrincipal principal,
			@Parameter(description = "The schedule key.") @PathVariable String key,
			@Parameter(hidden = true)
			@RequestHeader(name = HttpHeaders.CONTENT_TYPE, required = false) @Nullable String mediaType,
			@Parameter(hidden = true) InputStream body) throws IOException {
		return switch (BodyReader.readRequest(mediaType, body)) {
			case BodyResult.Refused refused -> ScheduleError.of(refused.problem()).response();
			case BodyResult.Read read -> responseOf(schedules.change(principal, key, read.fields()));
		};
	}

	@DeleteMapping(PATH + "/{key}")
	@Operation(summary = "Delete a schedule",
			description = "Deletes 1 schedule. The OpenCelium user needs the access level edit on the workflow of the"
					+ " schedule and no role. The request has no header If-Match. A run that waits or is open continues. A"
					+ " sender that was deleted after its login gets the answer to a request without a valid token.")
	@ApiResponse(responseCode = "204", description = "The schedule is deleted.")
	@ApiResponse(responseCode = "403", description = ACCESS_DENIED_TEXT)
	@ApiResponse(responseCode = "404", description = SCHEDULE_NOT_FOUND_TEXT)
	ResponseEntity<?> delete(@AuthenticationPrincipal UserPrincipal principal,
			@Parameter(description = "The schedule key.") @PathVariable String key) {
		return schedules.delete(principal, key) ? ResponseEntity.noContent().build()
				: ScheduleError.SCHEDULE_NOT_FOUND.response();
	}

	@PostMapping(PATH + "/switch")
	@Operation(summary = "Switch a list of schedules on or off",
			description = "Switches each schedule of the list on or off, or none: an unknown key or a refusal of 1 schedule"
					+ " changes no schedule. The OpenCelium user needs the access level edit on the workflow of each"
					+ " schedule and no role. Core examines the access again directly before each write. When it changes"
					+ " during the request, the schedules that core wrote before keep the new switch. A schedule that is on"
					+ " again gets its next time after now, in the applied time zone of its workflow, and it starts no run"
					+ " for the times in between. A changed switch sets the count of the skipped starts back to 0. A schedule"
					+ " that has the switch already keeps its next time and this count. A run that waits or is open"
					+ " continues. A sender that was deleted after its login gets the answer to a request without a valid"
					+ " token.",
			requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
					description = "The schedule keys and the switch, at most " + BodyReader.MAX_BYTES + " bytes.",
					content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
							schema = @Schema(implementation = SwitchForm.class))))
	@ApiResponse(responseCode = "204", description = "Each schedule of the list has the switch. A schedule that another"
			+ " request deletes during this request stays deleted. A schedule whose workflow the OpenCelium user can no"
			+ " longer access during this request does not change.")
	@ApiResponse(responseCode = "400", description = FIELD_ERROR_TEXT + INVALID_BODY_TEXT,
			content = @Content(mediaType = ApiDocs.PROBLEM_JSON,
					schema = @Schema(allOf = { ApiProblem.class, ScheduleErrors.class })))
	@ApiResponse(responseCode = "403", description = LIST_ACCESS_DENIED_TEXT)
	@ApiResponse(responseCode = "404", description = LIST_NOT_FOUND_TEXT)
	@ApiResponse(responseCode = "413", description = BODY_TOO_LARGE_TEXT)
	@ApiResponse(responseCode = "415", description = MEDIA_TYPE_TEXT)
	ResponseEntity<?> switchList(@AuthenticationPrincipal UserPrincipal principal,
			@Parameter(hidden = true)
			@RequestHeader(name = HttpHeaders.CONTENT_TYPE, required = false) @Nullable String mediaType,
			@Parameter(hidden = true) InputStream body) throws IOException {
		return switch (BodyReader.readRequest(mediaType, body)) {
			case BodyResult.Refused refused -> ScheduleError.of(refused.problem()).response();
			case BodyResult.Read read -> responseOf(schedules.switchList(principal, read.fields()));
		};
	}

	@PostMapping(PATH + "/delete")
	@Operation(summary = "Delete a list of schedules",
			description = "Deletes each schedule of the list, or none: an unknown key or a refusal of 1 schedule deletes no"
					+ " schedule. The OpenCelium user needs the access level edit on the workflow of each schedule and no"
					+ " role. A run that waits or is open continues. A sender that was deleted after its login gets the"
					+ " answer to a request without a valid token.",
			requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
					description = "The schedule keys, at most " + BodyReader.MAX_BYTES + " bytes.",
					content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
							schema = @Schema(implementation = DeleteForm.class))))
	@ApiResponse(responseCode = "204", description = "Each schedule of the list is deleted.")
	@ApiResponse(responseCode = "400", description = FIELD_ERROR_TEXT + INVALID_BODY_TEXT,
			content = @Content(mediaType = ApiDocs.PROBLEM_JSON,
					schema = @Schema(allOf = { ApiProblem.class, ScheduleErrors.class })))
	@ApiResponse(responseCode = "403", description = LIST_ACCESS_DENIED_TEXT)
	@ApiResponse(responseCode = "404", description = LIST_NOT_FOUND_TEXT)
	@ApiResponse(responseCode = "413", description = BODY_TOO_LARGE_TEXT)
	@ApiResponse(responseCode = "415", description = MEDIA_TYPE_TEXT)
	ResponseEntity<?> deleteList(@AuthenticationPrincipal UserPrincipal principal,
			@Parameter(hidden = true)
			@RequestHeader(name = HttpHeaders.CONTENT_TYPE, required = false) @Nullable String mediaType,
			@Parameter(hidden = true) InputStream body) throws IOException {
		return switch (BodyReader.readRequest(mediaType, body)) {
			case BodyResult.Refused refused -> ScheduleError.of(refused.problem()).response();
			case BodyResult.Read read -> responseOf(schedules.deleteList(principal, read.fields()));
		};
	}

	@GetMapping(PATH)
	@Operation(summary = "List the schedules",
			description = "A JSON array without pages: the read form of each schedule of each workflow that the OpenCelium"
					+ " user owns, and of each workflow with an ACL entry for the user or for each OpenCelium user. The"
					+ " access level view is sufficient, and the OpenCelium user needs no role. The order is by workflow"
					+ " name, schedule name and schedule key, and the 2 names are not case-sensitive. The tenant admin gets"
					+ " only the schedules of the workflows that it owns or that are shared with it, and the query"
					+ " parameter all=true gives it each schedule of the tenant. A schedule of a deleted workflow is not in"
					+ " the list.")
	@Parameter(name = "all", in = ParameterIn.QUERY, schema = @Schema(type = "string", allowableValues = "true"),
			description = "With the value true: the list of each schedule of the tenant, in the same form. Only for the"
					+ " permission rule tenant admin, and another OpenCelium user gets 403 with the error access-denied,"
					+ " also together with the query parameter workflow.")
	@ApiResponse(responseCode = "200", description = "The schedules; an empty array when there is none.",
			content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
					array = @ArraySchema(schema = @Schema(implementation = ScheduleResponse.class))))
	@ApiResponse(responseCode = "403", description = "access-denied: the query parameter all=true, and the OpenCelium"
			+ " user does not pass the permission rule tenant admin.")
	@ApiResponse(responseCode = "404", description = "workflow-not-found: the query parameter workflow, and no workflow"
			+ " has the key, or the OpenCelium user has no access to it.")
	ResponseEntity<?> list(@AuthenticationPrincipal UserPrincipal principal,
			@Parameter(description = "A workflow key: only the schedules of this workflow. The tenant admin can give each"
					+ " workflow of the tenant, also without all=true.")
			@RequestParam(required = false) @Nullable String workflow) {
		return workflow == null ? responseOf(schedules.list(principal)) : listOfWorkflow(principal, workflow);
	}

	@TenantAdminOnly
	@GetMapping(path = PATH, params = ALL_SCHEDULES)
	@Hidden
	ResponseEntity<?> listAll(@AuthenticationPrincipal UserPrincipal principal,
			@RequestParam(required = false) @Nullable String workflow) {
		return workflow == null ? responseOf(schedules.listAll(principal)) : listOfWorkflow(principal, workflow);
	}

	@PostMapping(PATH + "/preview")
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
			+ " workflow key in the body, core has no time zone and does not examine the cron rule." + INVALID_BODY_TEXT,
			content = @Content(mediaType = ApiDocs.PROBLEM_JSON,
					schema = @Schema(allOf = { ApiProblem.class, ScheduleErrors.class })))
	@ApiResponse(responseCode = "404", description = WORKFLOW_NOT_FOUND_TEXT)
	@ApiResponse(responseCode = "413", description = BODY_TOO_LARGE_TEXT)
	@ApiResponse(responseCode = "415", description = MEDIA_TYPE_TEXT)
	ResponseEntity<?> preview(@AuthenticationPrincipal UserPrincipal principal,
			@Parameter(hidden = true)
			@RequestHeader(name = HttpHeaders.CONTENT_TYPE, required = false) @Nullable String mediaType,
			@Parameter(hidden = true) InputStream body) throws IOException {
		return switch (BodyReader.readRequest(mediaType, body)) {
			case BodyResult.Refused refused -> ScheduleError.of(refused.problem()).response();
			case BodyResult.Read read -> responseOf(schedules.preview(principal, read.fields()));
		};
	}

	private ResponseEntity<?> listOfWorkflow(UserPrincipal principal, String workflow) {
		return schedules.listOfWorkflow(principal, workflow)
			.<ResponseEntity<?>>map(ScheduleController::responseOf)
			.orElseGet(ScheduleError.WORKFLOW_NOT_FOUND::response);
	}

	private static ResponseEntity<?> responseOf(List<ScheduleWithRuns> found) {
		return ResponseEntity.ok(found.stream().map(ScheduleResponse::of).toList());
	}

	private static ResponseEntity<?> responseOf(MakeResult result) {
		return switch (result) {
			case MakeResult.Made made ->
				ResponseEntity.status(HttpStatus.CREATED).body(ScheduleResponse.of(made.schedule()));
			case MakeResult.Invalid invalid -> ScheduleError.INVALID_FIELDS.responseWithErrors(invalid.errors());
			case MakeResult.WorkflowNotFound _ -> ScheduleError.WORKFLOW_NOT_FOUND.response();
		};
	}

	private static ResponseEntity<?> responseOf(ChangeResult result) {
		return switch (result) {
			case ChangeResult.Changed changed -> ResponseEntity.ok(ScheduleResponse.of(changed.schedule()));
			case ChangeResult.Invalid invalid -> ScheduleError.INVALID_FIELDS.responseWithErrors(invalid.errors());
			case ChangeResult.NotFound _ -> ScheduleError.SCHEDULE_NOT_FOUND.response();
		};
	}

	private static ResponseEntity<?> responseOf(ListWriteResult result) {
		return switch (result) {
			case ListWriteResult.Written _ -> ResponseEntity.noContent().build();
			case ListWriteResult.Invalid invalid -> ScheduleError.INVALID_FIELDS.responseWithErrors(invalid.errors());
			case ListWriteResult.NotFound notFound -> ScheduleError.SCHEDULE_NOT_FOUND.responseWithKeys(notFound.keys());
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
	@Schema(name = "ScheduleMake", description = "The body of the make of a schedule. The body has no other field.")
	record MakeForm(
			@Schema(description = "The workflow key.", requiredMode = Schema.RequiredMode.REQUIRED) String workflow,
			@Schema(description = "The schedule name: 1 to " + FieldRules.NAME_MAX_LENGTH + " characters, and no control"
					+ " character.", requiredMode = Schema.RequiredMode.REQUIRED) String name,
			@Schema(description = CRON_TEXT, requiredMode = Schema.RequiredMode.REQUIRED) String cron,
			@Schema(description = "true for a schedule that is on. Without this field, the schedule is on.",
					defaultValue = "true") Boolean enabled) {

	}

	/// Only for the OpenAPI document: the endpoint reads the body as a map, so that it can name each incorrect field.
	@Schema(name = "SchedulePreview", description = "The body of the preview. The body has no other field.")
	record PreviewForm(
			@Schema(description = "The workflow key.", requiredMode = Schema.RequiredMode.REQUIRED) String workflow,
			@Schema(description = CRON_TEXT, requiredMode = Schema.RequiredMode.REQUIRED) String cron) {

	}

	/// Only for the OpenAPI document: the endpoint reads the body as a map, so that it can name each incorrect field.
	@Schema(name = "ScheduleChange", description = "The body of the change of a schedule. The body has no other field, and"
			+ " each field is optional.")
	record ChangeForm(
			@Schema(description = "The schedule name: 1 to " + FieldRules.NAME_MAX_LENGTH + " characters, and no control"
					+ " character.") String name,
			@Schema(description = CRON_TEXT) String cron,
			@Schema(description = "true to switch the schedule on, and false to switch it off.") Boolean enabled) {

	}

	/// Only for the OpenAPI document: the endpoint reads the body as a map, so that it can name each incorrect field.
	@Schema(name = "ScheduleSwitch", description = "The body of the switch of a list of schedules. The body has no other"
			+ " field.")
	record SwitchForm(
			@ArraySchema(minItems = 1, maxItems = ScheduleKeys.MAX_KEYS, arraySchema = @Schema(description = KEYS_TEXT,
					requiredMode = Schema.RequiredMode.REQUIRED)) List<String> keys,
			@Schema(description = "true to switch each schedule on, and false to switch each one off.",
					requiredMode = Schema.RequiredMode.REQUIRED) Boolean enabled) {

	}

	/// Only for the OpenAPI document: the endpoint reads the body as a map, so that it can name each incorrect field.
	@Schema(name = "ScheduleDelete", description = "The body of the delete of a list of schedules. The body has no other"
			+ " field.")
	record DeleteForm(
			@ArraySchema(minItems = 1, maxItems = ScheduleKeys.MAX_KEYS, arraySchema = @Schema(description = KEYS_TEXT,
					requiredMode = Schema.RequiredMode.REQUIRED)) List<String> keys) {

	}

}
