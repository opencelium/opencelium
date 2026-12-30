package io.opencelium.core.trigger.webhook;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.jspecify.annotations.Nullable;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.config.ApiDocs;
import io.opencelium.core.config.ApiPath;
import io.opencelium.core.config.ApiProblem;
import io.opencelium.core.trigger.shared.BodyReader;
import io.opencelium.core.trigger.shared.BodyResult;
import io.opencelium.core.trigger.shared.FieldRules;

@RestController
@Tag(name = "Webhooks", description = "The endpoints through which another system starts a workflow. Each webhook belongs"
		+ " to 1 workflow and has its own access key.")
class WebhookController {

	static final String PATH = ApiPath.PREFIX + "/webhooks";

	private final WebhookService webhooks;

	WebhookController(WebhookService webhooks) {
		this.webhooks = webhooks;
	}

	@PostMapping(PATH)
	@Operation(summary = "Make a webhook",
			description = "Makes a webhook of 1 workflow, and gives its read form and its access key. This response shows the"
					+ " access key 1 time, and no other response shows it: core keeps only a hash of the access key. The"
					+ " response has the header Cache-Control: no-store. The OpenCelium user needs the access level edit on"
					+ " the workflow and no role. A workflow can have many webhooks, and 2 webhooks can have the same name. A"
					+ " request with an error makes no webhook. A sender that was deleted after its login gets the answer to"
					+ " a request without a valid token.",
			requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
					description = "The webhook, at most " + BodyReader.MAX_BYTES + " bytes.",
					content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
							schema = @Schema(implementation = MakeForm.class))))
	@ApiResponse(responseCode = "201", description = "The read form of the new webhook, and its access key. Only this"
			+ " response shows the access key, 1 time. The response has the header Cache-Control: no-store.",
			content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
					schema = @Schema(implementation = MadeWebhookResponse.class)))
	@ApiResponse(responseCode = "400", description = "invalid-webhook: a field of the body breaks a rule. The field errors"
			+ " names each such field with a problem code: unknown-field, missing-field, wrong-type or wrong-form. A field"
			+ " of an expected parameter has the place of its entry in its name, for example parameters[0].path."
			+ " invalid-webhook-body: the body is not exactly 1 JSON object, or an object in it has the same key 2 times,"
			+ " or it is above a limit of the JSON reader.",
			content = @Content(mediaType = ApiDocs.PROBLEM_JSON,
					schema = @Schema(allOf = { ApiProblem.class, WebhookErrors.class })))
	@ApiResponse(responseCode = "403", description = "access-denied: the OpenCelium user has an access level below edit on"
			+ " the workflow. Also for a locked OpenCelium user, and for a tenant admin who is not the owner of the workflow"
			+ " and who lost the role ADMIN after its login. This error comes before the error of another field.")
	@ApiResponse(responseCode = "404", description = "workflow-not-found: no workflow has the key, or the OpenCelium user"
			+ " has no access to it. This error comes before the error of another field.")
	@ApiResponse(responseCode = "413", description = "body-too-large: the body is larger than " + BodyReader.MAX_BYTES
			+ " bytes.")
	@ApiResponse(responseCode = "415", description = "unsupported-media-type: the body does not have the media type"
			+ " application/json.")
	ResponseEntity<?> make(@AuthenticationPrincipal UserPrincipal principal,
			@Parameter(hidden = true)
			@RequestHeader(name = HttpHeaders.CONTENT_TYPE, required = false) @Nullable String mediaType,
			@Parameter(hidden = true) InputStream body) throws IOException {
		return switch (BodyReader.readRequest(mediaType, body)) {
			case BodyResult.Refused refused -> WebhookError.of(refused.problem()).response();
			case BodyResult.Read read -> responseOf(webhooks.make(principal, read.fields()));
		};
	}

	@GetMapping(PATH + "/{key}")
	@Operation(summary = "Read a webhook",
			description = "Gives the read form of the webhook to each OpenCelium user with the access level view or higher on"
					+ " its workflow. The OpenCelium user needs no role. The read form never has the access key. The workflow"
					+ " name and the access level are those at the time of the read.")
	@ApiResponse(responseCode = "200", description = "The read form of the webhook.",
			content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
					schema = @Schema(implementation = WebhookResponse.class)))
	@ApiResponse(responseCode = "404", description = "webhook-not-found: no webhook has the key, the OpenCelium user has no"
			+ " access to the workflow of the webhook, or the workflow is deleted.")
	ResponseEntity<?> read(@AuthenticationPrincipal UserPrincipal principal,
			@Parameter(description = "The webhook key.") @PathVariable String key) {
		return webhooks.read(principal, key)
			.<ResponseEntity<?>>map(found -> ResponseEntity.ok(WebhookResponse.of(found)))
			.orElseGet(WebhookError.WEBHOOK_NOT_FOUND::response);
	}

	private static ResponseEntity<?> responseOf(MakeResult result) {
		return switch (result) {
			case MakeResult.Made made -> ResponseEntity.status(HttpStatus.CREATED)
				.cacheControl(CacheControl.noStore())
				.body(MadeWebhookResponse.of(made));
			case MakeResult.Invalid invalid -> WebhookError.INVALID_FIELDS.responseWithErrors(invalid.errors());
			case MakeResult.WorkflowNotFound _ -> WebhookError.WORKFLOW_NOT_FOUND.response();
		};
	}

	/// Only for the OpenAPI document: the endpoint reads the body as a map, so that it can name each incorrect field.
	@Schema(name = "WebhookMake", description = "The body of the make of a webhook. The body has no other field.")
	record MakeForm(
			@Schema(description = "The workflow key.", requiredMode = Schema.RequiredMode.REQUIRED) String workflow,
			@Schema(description = "The webhook name: 1 to " + FieldRules.NAME_MAX_LENGTH + " characters, and no control"
					+ " character.", requiredMode = Schema.RequiredMode.REQUIRED) String name,
			@Schema(description = "true for a webhook that is on. Without this field, the webhook is on.",
					defaultValue = "true") Boolean enabled,
			@Schema(description = WebhookResponse.CALL_FORM_TEXT + " Without this field, the call form is link-and-key.",
					allowableValues = { "link-and-key", "link-only" }, defaultValue = "link-and-key") String callForm,
			@Schema(description = "The expected parameters, at most " + ParameterFields.MAX_PARAMETERS + ": the"
					+ " values that core examines in each call. An incorrect one stops the call, and a value that is not in"
					+ " this list stops no call. Without this field, core examines no value.")
			List<WebhookParameter> parameters) {

	}

}
