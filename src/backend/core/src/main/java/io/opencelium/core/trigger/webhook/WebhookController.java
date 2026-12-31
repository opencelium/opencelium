package io.opencelium.core.trigger.webhook;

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
import org.springframework.http.CacheControl;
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
import io.opencelium.core.trigger.shared.BodyReader;
import io.opencelium.core.trigger.shared.BodyResult;
import io.opencelium.core.trigger.shared.FieldRules;

@RestController
@Tag(name = "Webhooks", description = "The endpoints through which another system starts a workflow. Each webhook belongs"
		+ " to 1 workflow and has its own access key or signature key.")
class WebhookController {

	static final String PATH = ApiPath.PREFIX + "/webhooks";

	private static final String ALL_WEBHOOKS = "all=true";

	private static final String FIELD_ERROR_TEXT = "invalid-webhook: a field of the body breaks a rule. The field errors"
			+ " names each such field with a problem code: unknown-field, missing-field, wrong-type or wrong-form. A field"
			+ " of an expected parameter has the place of its entry in its name, for example parameters[0].path, and a field of"
			+ " the signature has a name such as signature.header.";

	private static final String INVALID_BODY_TEXT = " invalid-webhook-body: the body is not exactly 1 JSON object, or an"
			+ " object in it has the same key 2 times, or it is above a limit of the JSON reader.";

	private static final String WEBHOOK_NOT_FOUND_TEXT = "webhook-not-found: no webhook has the key, the OpenCelium user"
			+ " has no access to the workflow of the webhook, or the workflow is deleted.";

	private static final String ACCESS_DENIED_TEXT = "access-denied: the OpenCelium user has an access level below edit on"
			+ " the workflow. Also for a locked OpenCelium user, and for a tenant admin who is not the owner of the workflow"
			+ " and who lost the role ADMIN after its login.";

	private static final String BEFORE_A_FIELD_TEXT = " This error comes before the error of a field.";

	private static final String BODY_TOO_LARGE_TEXT = "body-too-large: the body is larger than " + BodyReader.MAX_BYTES
			+ " bytes.";

	private static final String MEDIA_TYPE_TEXT = "unsupported-media-type: the body does not have the media type"
			+ " application/json.";

	private static final String NAME_TEXT = "The webhook name: 1 to " + FieldRules.NAME_MAX_LENGTH + " characters, and no"
			+ " control character.";

	private static final String PARAMETERS_TEXT = "The expected parameters, at most " + ParameterFields.MAX_PARAMETERS
			+ ": the values that core examines in each call. An incorrect one stops the call, and a value that is not in this"
			+ " list stops no call.";

	private static final String SIGNATURE_KEY_TEXT = "The signature key that the other system has already: "
			+ SignatureKey.MIN_LENGTH + " to " + SignatureKey.MAX_LENGTH + " characters, no control character and no half of a"
			+ " surrogate pair. Without this field, core makes the signature key. No response shows the text of this field.";

	private static final String SIGNATURE_TEXT = "How the other system sends the signature of a call.";

	private final WebhookService webhooks;

	WebhookController(WebhookService webhooks) {
		this.webhooks = webhooks;
	}

	@PostMapping(PATH)
	@Operation(summary = "Make a webhook",
			description = "Makes a webhook of 1 workflow, and gives its read form and the key that core made for its call"
					+ " form. For link-and-key and link-only, this key is the access key, and core keeps only a hash of it. For"
					+ " signed, it is the signature key, which core keeps encrypted. When the request has a signature key, the"
					+ " response has no key. This response shows the new key 1 time, and no other response shows it. The"
					+ " response has the header Cache-Control: no-store. The OpenCelium user needs the access level edit on"
					+ " the workflow and no role. A workflow can have many webhooks, and 2 webhooks can have the same name. A"
					+ " request with an error makes no webhook. A sender that was deleted after its login gets the answer to"
					+ " a request without a valid token.",
			requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
					description = "The webhook, at most " + BodyReader.MAX_BYTES + " bytes.",
					content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
							schema = @Schema(implementation = MakeForm.class))))
	@ApiResponse(responseCode = "201", description = "The read form of the new webhook, and the access key or the signature"
			+ " key that core made. Only this response shows the key, 1 time. The response has the header Cache-Control:"
			+ " no-store.",
			content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
					schema = @Schema(implementation = WebhookWithNewKeyResponse.class)))
	@ApiResponse(responseCode = "400", description = FIELD_ERROR_TEXT + INVALID_BODY_TEXT,
			content = @Content(mediaType = ApiDocs.PROBLEM_JSON,
					schema = @Schema(allOf = { ApiProblem.class, WebhookErrors.class })))
	@ApiResponse(responseCode = "403", description = ACCESS_DENIED_TEXT + " This error comes before the error of another"
			+ " field.")
	@ApiResponse(responseCode = "404", description = "workflow-not-found: no workflow has the key, or the OpenCelium user"
			+ " has no access to it. This error comes before the error of another field.")
	@ApiResponse(responseCode = "413", description = BODY_TOO_LARGE_TEXT)
	@ApiResponse(responseCode = "415", description = MEDIA_TYPE_TEXT)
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
					+ " its workflow. The OpenCelium user needs no role. The read form never has the access key or the"
					+ " signature key. The workflow name, the access level and the state of the last run are those at the time"
					+ " of the read.")
	@ApiResponse(responseCode = "200", description = "The read form of the webhook.",
			content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
					schema = @Schema(implementation = WebhookResponse.class)))
	@ApiResponse(responseCode = "404", description = WEBHOOK_NOT_FOUND_TEXT)
	ResponseEntity<?> read(@AuthenticationPrincipal UserPrincipal principal,
			@Parameter(description = "The webhook key.") @PathVariable String key) {
		return webhooks.read(principal, key)
			.<ResponseEntity<?>>map(found -> ResponseEntity.ok(WebhookResponse.of(found)))
			.orElseGet(WebhookError.WEBHOOK_NOT_FOUND::response);
	}

	@PatchMapping(PATH + "/{key}")
	@Operation(summary = "Change a webhook",
			description = "Changes the name, the switch, the call form, the signature or the expected parameters of the"
					+ " webhook, and gives its read form. A field that the body does not have, or that is null, stays as it is."
					+ " The fields signature and parameters each replace the stored value in full. The OpenCelium user needs the"
					+ " access level edit on the workflow of the webhook and no role. A changed call form keeps the access key,"
					+ " the signature key and the signature. Thus everyone who had a link of the call form link-only still knows"
					+ " the access key, and only a new access key stops these callers. When the webhook does not have the key of"
					+ " its new call form, core makes this key, and this response shows it 1 time, with the header"
					+ " Cache-Control: no-store. When another request gave the webhook this key at the same time, the response"
					+ " has no key. A change to signed needs a signature, in the webhook or in the body. After a move of the"
					+ " workflow to a new owner, ask for a new access key or a new signature key before you switch the webhook"
					+ " on: the old owner can still know the old one. The change applies immediately, also to a call whose body"
					+ " core did not read in full yet. The request has no header If-Match, and the last change applies. A run"
					+ " that waits or is open continues without a change. A request with an error changes nothing. A sender that"
					+ " was deleted after its login gets the answer to a request without a valid token.",
			requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
					description = "The fields to change, at most " + BodyReader.MAX_BYTES + " bytes.",
					content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
							schema = @Schema(implementation = ChangeForm.class))))
	@ApiResponse(responseCode = "200", description = "The read form of the webhook after the change, and the access key"
			+ " or the signature key when core made one. Only this response shows such a key, 1 time, and it then has the"
			+ " header Cache-Control: no-store.",
			content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
					schema = @Schema(implementation = WebhookWithNewKeyResponse.class)))
	@ApiResponse(responseCode = "400", description = FIELD_ERROR_TEXT + " The workflow of a webhook cannot change, so the"
			+ " field workflow is an unknown-field, and also the field signatureKey. The field signature is a missing-field"
			+ " for a change to the call form signed of a webhook without a signature." + INVALID_BODY_TEXT,
			content = @Content(mediaType = ApiDocs.PROBLEM_JSON,
					schema = @Schema(allOf = { ApiProblem.class, WebhookErrors.class })))
	@ApiResponse(responseCode = "403", description = ACCESS_DENIED_TEXT + BEFORE_A_FIELD_TEXT)
	@ApiResponse(responseCode = "404", description = WEBHOOK_NOT_FOUND_TEXT + BEFORE_A_FIELD_TEXT)
	@ApiResponse(responseCode = "413", description = BODY_TOO_LARGE_TEXT)
	@ApiResponse(responseCode = "415", description = MEDIA_TYPE_TEXT)
	ResponseEntity<?> change(@AuthenticationPrincipal UserPrincipal principal,
			@Parameter(description = "The webhook key.") @PathVariable String key,
			@Parameter(hidden = true)
			@RequestHeader(name = HttpHeaders.CONTENT_TYPE, required = false) @Nullable String mediaType,
			@Parameter(hidden = true) InputStream body) throws IOException {
		return switch (BodyReader.readRequest(mediaType, body)) {
			case BodyResult.Refused refused -> WebhookError.of(refused.problem()).response();
			case BodyResult.Read read -> responseOf(webhooks.change(principal, key, read.fields()));
		};
	}

	@PostMapping(PATH + "/{key}/access-key")
	@Operation(summary = "Replace the access key of a webhook",
			description = "Makes a new access key of the webhook, and gives the read form and the new access key. This"
					+ " response shows the access key 1 time, and no other response shows it: core keeps only a hash of the"
					+ " access key. The response has the header Cache-Control: no-store. The old access key is incorrect"
					+ " immediately, also for a call whose body core did not read in full yet. The other fields of the webhook"
					+ " stay, and a webhook that is off stays off. A webhook with the call form signed accepts no access key,"
					+ " also not the new one. The OpenCelium user needs the access level edit on the workflow of the webhook"
					+ " and no role. The request has no body. A run that waits or is open continues. A sender that was deleted"
					+ " after its login gets the answer to a request without a valid token.")
	@ApiResponse(responseCode = "200", description = "The read form of the webhook, and its new access key. Only this"
			+ " response shows the access key, 1 time. The response has the header Cache-Control: no-store.",
			content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
					schema = @Schema(implementation = WebhookWithAccessKeyResponse.class)))
	@ApiResponse(responseCode = "403", description = ACCESS_DENIED_TEXT)
	@ApiResponse(responseCode = "404", description = WEBHOOK_NOT_FOUND_TEXT)
	ResponseEntity<?> replaceAccessKey(@AuthenticationPrincipal UserPrincipal principal,
			@Parameter(description = "The webhook key.") @PathVariable String key) {
		return webhooks.replaceAccessKey(principal, key)
			.<ResponseEntity<?>>map(
					replaced -> responseWithAKey(HttpStatus.OK, WebhookWithAccessKeyResponse.of(replaced)))
			.orElseGet(WebhookError.WEBHOOK_NOT_FOUND::response);
	}

	@PostMapping(PATH + "/{key}/signature-key")
	@Operation(summary = "Replace the signature key of a webhook",
			description = "Replaces the signature key of the webhook, and gives the read form. Without a signature key in"
					+ " the body, core makes one, and this response shows it 1 time, with the header Cache-Control: no-store."
					+ " A signature key from the body is in no response. The old signature key is incorrect immediately, also"
					+ " for a call whose body core did not read in full yet. The request is permitted with each call form, so"
					+ " core can have the signature key of the other system before the change to the call form signed."
					+ " Change the field signature of the webhook before the other system sends its first signed call, also when"
					+ " the call form is not signed: without this field, a run can show the header with the signature. The"
					+ " other fields of the webhook stay, and a webhook that is off stays off. The OpenCelium user needs the"
					+ " access level edit on the workflow of the webhook and no role. The request has no header If-Match, and"
					+ " the last request applies. A run that waits or is open continues. A sender that was deleted after its"
					+ " login gets the answer to a request without a valid token.",
			requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(
					description = "Optional: the signature key, at most " + BodyReader.MAX_BYTES + " bytes.",
					content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
							schema = @Schema(implementation = SignatureKeyForm.class))))
	@ApiResponse(responseCode = "200", description = "The read form of the webhook, and the new signature key when core"
			+ " made it. Only this response shows such a key, 1 time, and it then has the header Cache-Control: no-store.",
			content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
					schema = @Schema(implementation = WebhookWithNewKeyResponse.class)))
	@ApiResponse(responseCode = "400", description = FIELD_ERROR_TEXT + INVALID_BODY_TEXT,
			content = @Content(mediaType = ApiDocs.PROBLEM_JSON,
					schema = @Schema(allOf = { ApiProblem.class, WebhookErrors.class })))
	@ApiResponse(responseCode = "403", description = ACCESS_DENIED_TEXT + BEFORE_A_FIELD_TEXT)
	@ApiResponse(responseCode = "404", description = WEBHOOK_NOT_FOUND_TEXT + BEFORE_A_FIELD_TEXT)
	@ApiResponse(responseCode = "413", description = BODY_TOO_LARGE_TEXT)
	@ApiResponse(responseCode = "415", description = MEDIA_TYPE_TEXT)
	ResponseEntity<?> replaceSignatureKey(@AuthenticationPrincipal UserPrincipal principal,
			@Parameter(description = "The webhook key.") @PathVariable String key,
			@Parameter(hidden = true)
			@RequestHeader(name = HttpHeaders.CONTENT_TYPE, required = false) @Nullable String mediaType,
			@Parameter(hidden = true) InputStream body) throws IOException {
		return switch (BodyReader.readOptionalRequest(mediaType, body)) {
			case BodyResult.Refused refused -> WebhookError.of(refused.problem()).response();
			case BodyResult.Read read -> responseOf(webhooks.replaceSignatureKey(principal, key, read.fields()));
		};
	}

	@DeleteMapping(PATH + "/{key}")
	@Operation(summary = "Delete a webhook",
			description = "Deletes 1 webhook and its signature key. Each later call of it gets the status code 404, also a"
					+ " call whose body core did not read in full yet. The OpenCelium user needs the access level edit on the"
					+ " workflow of the webhook and no role. The request has no header If-Match. A run that waits or is open"
					+ " continues. A sender that was deleted after its login gets the answer to a request without a valid"
					+ " token.")
	@ApiResponse(responseCode = "204", description = "The webhook is deleted.")
	@ApiResponse(responseCode = "403", description = ACCESS_DENIED_TEXT)
	@ApiResponse(responseCode = "404", description = WEBHOOK_NOT_FOUND_TEXT)
	ResponseEntity<?> delete(@AuthenticationPrincipal UserPrincipal principal,
			@Parameter(description = "The webhook key.") @PathVariable String key) {
		return webhooks.delete(principal, key) ? ResponseEntity.noContent().build()
				: WebhookError.WEBHOOK_NOT_FOUND.response();
	}

	@GetMapping(PATH)
	@Operation(summary = "List the webhooks",
			description = "A JSON array without pages: the read form of each webhook of each workflow that the OpenCelium"
					+ " user owns, and of each workflow with an ACL entry for the user or for each OpenCelium user. The"
					+ " access level view is sufficient, and the OpenCelium user needs no role. The list never has an access"
					+ " key or a signature key. The order is by workflow name, webhook name and webhook key, and the 2 names"
					+ " are not case-sensitive. The tenant admin gets only the webhooks of the workflows that it owns or that"
					+ " are shared with it, and the query parameter all=true gives it each webhook of the tenant. A webhook of a"
					+ " deleted workflow is not in the list.")
	@Parameter(name = "all", in = ParameterIn.QUERY, schema = @Schema(type = "string", allowableValues = "true"),
			description = "With the value true: the list of each webhook of the tenant, in the same form. Only for the"
					+ " permission rule tenant admin, and another OpenCelium user gets 403 with the error access-denied,"
					+ " also together with the query parameter workflow.")
	@ApiResponse(responseCode = "200", description = "The webhooks; an empty array when there is none.",
			content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
					array = @ArraySchema(schema = @Schema(implementation = WebhookResponse.class))))
	@ApiResponse(responseCode = "403", description = "access-denied: the query parameter all=true, and the OpenCelium"
			+ " user does not pass the permission rule tenant admin.")
	@ApiResponse(responseCode = "404", description = "workflow-not-found: the query parameter workflow, and no workflow"
			+ " has the key, or the OpenCelium user has no access to it.")
	ResponseEntity<?> list(@AuthenticationPrincipal UserPrincipal principal,
			@Parameter(description = "A workflow key: only the webhooks of this workflow. The tenant admin can give each"
					+ " workflow of the tenant, also without all=true.")
			@RequestParam(required = false) @Nullable String workflow) {
		return workflow == null ? responseOf(webhooks.list(principal)) : listOfWorkflow(principal, workflow);
	}

	@TenantAdminOnly
	@GetMapping(path = PATH, params = ALL_WEBHOOKS)
	@Hidden
	ResponseEntity<?> listAll(@AuthenticationPrincipal UserPrincipal principal,
			@RequestParam(required = false) @Nullable String workflow) {
		return workflow == null ? responseOf(webhooks.listAll(principal)) : listOfWorkflow(principal, workflow);
	}

	private ResponseEntity<?> listOfWorkflow(UserPrincipal principal, String workflow) {
		return webhooks.listOfWorkflow(principal, workflow)
			.<ResponseEntity<?>>map(WebhookController::responseOf)
			.orElseGet(WebhookError.WORKFLOW_NOT_FOUND::response);
	}

	private static ResponseEntity<?> responseOf(List<WebhookWithLastRun> found) {
		return ResponseEntity.ok(found.stream().map(WebhookResponse::of).toList());
	}

	private static ResponseEntity<?> responseOf(MakeResult result) {
		return switch (result) {
			case MakeResult.Made made ->
				responseWithAKey(HttpStatus.CREATED, WebhookWithNewKeyResponse.of(made.webhook()));
			case MakeResult.Invalid invalid -> WebhookError.INVALID_FIELDS.responseWithErrors(invalid.errors());
			case MakeResult.WorkflowNotFound _ -> WebhookError.WORKFLOW_NOT_FOUND.response();
		};
	}

	/// An HTTP client or a proxy must keep no copy of an access key or of a signature key.
	private static ResponseEntity<?> responseWithAKey(HttpStatus status, Object webhook) {
		return ResponseEntity.status(status).cacheControl(CacheControl.noStore()).body(webhook);
	}

	private static ResponseEntity<?> responseOf(ChangeResult result) {
		return switch (result) {
			case ChangeResult.Changed changed -> responseOfAChange(changed.webhook());
			case ChangeResult.Invalid invalid -> WebhookError.INVALID_FIELDS.responseWithErrors(invalid.errors());
			case ChangeResult.NotFound _ -> WebhookError.WEBHOOK_NOT_FOUND.response();
		};
	}

	private static ResponseEntity<?> responseOfAChange(WebhookWithNewKey changed) {
		WebhookWithNewKeyResponse webhook = WebhookWithNewKeyResponse.of(changed);
		return changed.showsAKey() ? responseWithAKey(HttpStatus.OK, webhook) : ResponseEntity.ok(webhook);
	}

	/// Only for the OpenAPI document: the endpoint reads the body as a map, so that it can name each incorrect field.
	@Schema(name = "WebhookMake", description = "The body of the make of a webhook. The body has no other field.")
	record MakeForm(
			@Schema(description = "The workflow key.", requiredMode = Schema.RequiredMode.REQUIRED) String workflow,
			@Schema(description = NAME_TEXT, requiredMode = Schema.RequiredMode.REQUIRED) String name,
			@Schema(description = "true for a webhook that is on. Without this field, the webhook is on.",
					defaultValue = "true") Boolean enabled,
			@Schema(description = WebhookResponse.CALL_FORM_TEXT + " Without this field, the call form is link-and-key.",
					allowableValues = { "link-and-key", "link-only", "signed" }, defaultValue = "link-and-key")
			String callForm,
			@Schema(description = SIGNATURE_TEXT + " The call form signed must have this field, and it is optional for each"
					+ " other call form.") WebhookSignature signature,
			@Schema(description = SIGNATURE_KEY_TEXT + " Only for the call form signed: with another call form, this field"
					+ " is an unknown-field.") String signatureKey,
			@Schema(description = PARAMETERS_TEXT + " Without this field, core examines no value.")
			List<WebhookParameter> parameters) {

	}

	/// Only for the OpenAPI document: the endpoint reads the body as a map, so that it can name each incorrect field.
	@Schema(name = "WebhookChange", description = "The body of the change of a webhook. The body has no other field, and"
			+ " each field is optional.")
	record ChangeForm(@Schema(description = NAME_TEXT) String name,
			@Schema(description = "true to switch the webhook on, and false to switch it off.") Boolean enabled,
			@Schema(description = WebhookResponse.CALL_FORM_TEXT + " A change to signed needs a signature, in the webhook"
					+ " or in this body.", allowableValues = { "link-and-key", "link-only", "signed" }) String callForm,
			@Schema(description = SIGNATURE_TEXT + " It replaces the stored one in full. Only a change to signed of a webhook"
					+ " without a signature must have it.") WebhookSignature signature,
			@Schema(description = PARAMETERS_TEXT + " This list replaces the stored one, and with an empty list, core"
					+ " examines no value.") List<WebhookParameter> parameters) {

	}

	/// Only for the OpenAPI document: the endpoint reads the body as a map, so that it can name each incorrect field.
	@Schema(name = "WebhookSignatureKey", description = "The body of a request for a new signature key. The body has no"
			+ " other field.")
	record SignatureKeyForm(@Schema(description = SIGNATURE_KEY_TEXT) String signatureKey) {

	}

}
