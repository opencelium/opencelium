package io.opencelium.core.trigger.call;

import java.util.Collections;
import java.util.Map;
import java.util.function.Supplier;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.HandlerMapping;

import io.opencelium.core.config.ApiDocs;
import io.opencelium.core.config.ApiPath;
import io.opencelium.core.config.ApiProblem;
import io.opencelium.core.trigger.webhook.AccessKeyPlace;

/// No method has the access key, a header or the body as an argument: Spring writes each argument to the log.
@RestController
@Tag(name = "Webhooks")
class WebhookCallController {

	static final String CALL_PATH = ApiPath.PREFIX + "/webhooks/{key}/call";

	private static final String ACCESS_KEY = "accessKey";

	static final String LINK_PATH = CALL_PATH + "/{" + ACCESS_KEY + "}";

	private static final String CALL_RULES = " A call needs no session JWT, and core ignores the header Authorization."
			+ " The response has the run ID, and it does not wait for the turn of the run. At its turn, the run uses the last"
			+ " saved version of the workflow, and the access levels of the owner of the workflow. Each other method on this"
			+ " path gets the status code 405 with the error code method-not-allowed. An error of a call never has the field"
			+ " instance, because the path of a call can hold the access key.";

	private static final String START_DATA = " The nodes of the workflow can read the query, the headers and the body of the"
			+ " call, for example {#webhook.query.$.host}, {#webhook.header.$.X-Event} and {#webhook.body.$.ticket.id}. A name"
			+ " that is more than 1 time in the query has a list of texts. The body is JSON when its media type is JSON and its"
			+ " JSON is correct, else it is a text. No node can read the headers " + AccessKeyPlace.HEADER_NAME
			+ ", Authorization and Proxy-Authorization, and the header that the field signature of the webhook names.";

	private static final String STARTED = "The run ID of the new run. The run waits for its turn.";

	private static final String NOT_FOUND = "webhook-not-found: no webhook has the key, the webhook is off, the access key"
			+ " is incorrect, the call form of the webhook does not permit this call, or the workflow is deleted.";

	private static final String SIGNATURE_NOT_CORRECT = " For a signed call, also: the webhook has no signature or no"
			+ " signature key, the call does not have the header with the signature exactly 1 time, or the signature is not"
			+ " correct.";

	private static final String SAME_RESPONSE = " The response is the same for each reason.";

	private static final String TOO_LARGE = "body-too-large: the body is larger than the limit of the installation setting "
			+ StartDataReader.MAX_BODY_SIZE_MB + ". Core did not keep a run record.";

	private static final String INCORRECT = "parameters-incorrect: the call does not have an expected parameter of the"
			+ " webhook that is required, or the value of an expected parameter has an incorrect type. The field errors names"
			+ " each such parameter, but no value. Also for a body that is above a limit for a path of a run, when the webhook"
			+ " has an expected parameter for the body. Core did not keep a run record.";

	private static final String MULTIPART = "unsupported-media-type: the body is a multipart body.";

	private static final String SKIPPED = "run-skipped: another run of the workflow waits or is open, and the last saved"
			+ " version of the workflow has the choice skip for its second start. Core did not keep a run record. A later"
			+ " call can be successful, after the end of that run.";

	private static final String QUEUE_FULL = "too-many-waiting: the most permitted runs of the tenant or of the workflow"
			+ " wait for their turn. Core did not keep a run record, and a later call can be successful.";

	private static final String FAILED = "start-failed: the start ended with an unexpected error. Core can have kept the run"
			+ " record, or not.";

	private static final Log log = LogFactory.getLog(WebhookCallController.class);

	private final WebhookCallService calls;

	private final StartDataReader startData;

	WebhookCallController(WebhookCallService calls, StartDataReader startData) {
		this.calls = calls;
		this.startData = startData;
	}

	@PostMapping(CALL_PATH)
	@Operation(summary = "Call a webhook with the access key in a header or with a signature",
			description = "Starts a run of the workflow of the webhook. With the header " + AccessKeyPlace.HEADER_NAME
					+ ", also an empty one, the call has an access key. The 2 call forms link-and-key and link-only accept it."
					+ " Without this header, the call is a signed call, and only the call form signed accepts it. The"
					+ " signature is the HMAC-SHA256 of the bytes of the body, with the signature key of the webhook as its"
					+ " key. A call without a body has the signature of 0 bytes. The field signature of the webhook gives the"
					+ " header of the signature, the prefix before it and its encoding. The call must have this header exactly"
					+ " 1 time." + START_DATA + CALL_RULES,
			parameters = @Parameter(name = AccessKeyPlace.HEADER_NAME, in = ParameterIn.HEADER,
					description = "The access key of the webhook. A signed call does not have this header.",
					schema = @Schema(type = "string")))
	@ApiResponse(responseCode = "200", description = STARTED,
			content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
					schema = @Schema(implementation = CallResponse.class)))
	@ApiResponse(responseCode = "400", description = INCORRECT, content = @Content(mediaType = ApiDocs.PROBLEM_JSON,
			schema = @Schema(allOf = { ApiProblem.class, CallErrors.class })))
	@ApiResponse(responseCode = "404", description = NOT_FOUND + SIGNATURE_NOT_CORRECT + SAME_RESPONSE)
	@ApiResponse(responseCode = "409", description = SKIPPED)
	@ApiResponse(responseCode = "413", description = TOO_LARGE)
	@ApiResponse(responseCode = "415", description = MULTIPART)
	@ApiResponse(responseCode = "429", description = QUEUE_FULL)
	@ApiResponse(responseCode = "500", description = FAILED)
	ResponseEntity<?> call(@Parameter(description = "The webhook key.") @PathVariable String key,
			HttpServletRequest request) {
		String accessKey = request.getHeader(AccessKeyPlace.HEADER_NAME);
		return accessKey == null ? responseToASignedCall(key, request)
				: responseToAnAccessKey(key, accessKey, AccessKeyPlace.HEADER, request);
	}

	@RequestMapping(path = LINK_PATH, method = { RequestMethod.GET, RequestMethod.POST })
	@Operation(summary = "Call a webhook with the access key in the link",
			description = "Starts a run of the workflow of the webhook. The access key is the last part of the link. Only the"
					+ " call form link-only accepts this call. The access log of a web server or of a proxy writes the link,"
					+ " and so the access key: everyone who reads this log can start the workflow." + START_DATA + CALL_RULES,
			parameters = @Parameter(name = ACCESS_KEY, in = ParameterIn.PATH, required = true,
					description = "The access key of the webhook.", schema = @Schema(type = "string")))
	@ApiResponse(responseCode = "200", description = STARTED,
			content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
					schema = @Schema(implementation = CallResponse.class)))
	@ApiResponse(responseCode = "400", description = INCORRECT, content = @Content(mediaType = ApiDocs.PROBLEM_JSON,
			schema = @Schema(allOf = { ApiProblem.class, CallErrors.class })))
	@ApiResponse(responseCode = "404", description = NOT_FOUND + SAME_RESPONSE)
	@ApiResponse(responseCode = "409", description = SKIPPED)
	@ApiResponse(responseCode = "413", description = TOO_LARGE)
	@ApiResponse(responseCode = "415", description = MULTIPART)
	@ApiResponse(responseCode = "429", description = QUEUE_FULL)
	@ApiResponse(responseCode = "500", description = FAILED)
	ResponseEntity<?> callWithTheLink(@Parameter(description = "The webhook key.") @PathVariable String key,
			HttpServletRequest request) {
		Map<?, ?> partsOfThePath = (Map<?, ?>) request.getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE);
		return responseToAnAccessKey(key, (String) partsOfThePath.get(ACCESS_KEY), AccessKeyPlace.LINK, request);
	}

	private ResponseEntity<?> responseToAnAccessKey(String key, String accessKey, AccessKeyPlace place,
			HttpServletRequest request) {
		return responseTo(() -> calls.callWithAnAccessKey(key, accessKey, place, () -> startData.readBody(request),
				(webhook, body) -> startData.startDataOf(request, body, accessKey, webhook.signatureHeader())));
	}

	private ResponseEntity<?> responseToASignedCall(String key, HttpServletRequest request) {
		return responseTo(() -> calls.callWithASignature(key, name -> Collections.list(request.getHeaders(name)),
				() -> startData.readBody(request),
				(webhook, body) -> startData.startDataOf(request, body, null, webhook.signatureHeader())));
	}

	private static ResponseEntity<?> responseTo(Supplier<CallResult> call) {
		try {
			return switch (call.get()) {
				// The media type is fixed, so that a header Accept of the caller cannot refuse the answer to a started run.
				case CallResult.Started started ->
					ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON).body(new CallResponse(started.run()));
				case CallResult.NotFound _ -> CallError.WEBHOOK_NOT_FOUND.response();
				case CallResult.BodyTooLarge _ -> CallError.BODY_TOO_LARGE.response();
				case CallResult.ParametersIncorrect incorrect ->
					CallError.PARAMETERS_INCORRECT.responseWithErrors(incorrect.errors());
				case CallResult.Skipped _ -> CallError.RUN_SKIPPED.response();
				case CallResult.QueueFull _ -> CallError.TOO_MANY_WAITING.response();
				case CallResult.Failed _ -> CallError.START_FAILED.response();
			};
		}
		catch (RuntimeException failure) {
			// Without the key, which is a text of an unknown caller until core finds it. Only the class of an exception goes
			// to the log: its text can hold a value of the database.
			log.error("A call of a webhook failed with an exception of the class " + failure.getClass().getName() + ".");
			return CallError.START_FAILED.response();
		}
	}

}
