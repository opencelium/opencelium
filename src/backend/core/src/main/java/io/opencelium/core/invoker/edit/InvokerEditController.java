package io.opencelium.core.invoker.edit;

import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

import com.fasterxml.jackson.annotation.JsonValue;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.InvalidMediaTypeException;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import io.opencelium.common.invoker.Invoker;
import io.opencelium.common.invoker.Operation;
import io.opencelium.core.auth.InUserLine;
import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.authz.ResourceAccessDeniedException;
import io.opencelium.core.config.ApiDocs;
import io.opencelium.core.config.ApiPath;
import io.opencelium.core.config.ApiProblem;
import io.opencelium.core.config.IfMatch;
import io.opencelium.core.invoker.json.InvokerJsonForm;
import io.opencelium.core.invoker.model.InvokerConfig;
import io.opencelium.core.invoker.shared.InvokerApiDocs;
import io.opencelium.core.invoker.shared.InvokerError;
import io.opencelium.core.invoker.store.InvokerInUseException;
import io.opencelium.core.invoker.store.InvokerService;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;

/**
 * The endpoints that change and remove the invokers that an OpenCelium user can use. Each endpoint makes 1 call of a
 * service, which holds the rules, and changes the result into a response. A session JWT is sufficient. A change needs
 * the access level {@code edit} on the invoker, and a delete needs the access level {@code delete}. An OpenCelium user
 * without an access level on an invoker gets the same response as for a key that no invoker has. An access level that
 * is too low is a refusal of the access control, and the endpoint gives it to the access-denied handler of the security
 * chain, which answers it with the status code 403 and the error {@code access-denied}. The change handles an
 * unexpected error as {@code change-failed}, but it hands the refusal on, so that the refusal never becomes
 * {@code change-failed}.
 * <p>
 * The change of the full invoker takes the JSON form of the invoker as its body and the revision number that the HTTP
 * client read in the header {@code If-Match}, for example {@code "7"}. The response has the status code 200, the JSON
 * form of the changed invoker, and the next revision number in the header {@code ETag}. A change that core refuses gets
 * the error of the refusal, and a JSON form that breaks the check gets the error {@code invalid-invoker} with the field
 * {@code errors}: 1 item for each error, with the JSONPath of its part, its code and its message, and no line number.
 * <p>
 * The change of 1 operation takes the operation ID in its path, the JSON form of the operation as its body, and the same
 * header. Its response is the same, except that its body is the JSON form of the changed operation. The change of some
 * parts is a {@code PATCH} request on the invoker: its body has some of the name, the description, the hint, the license
 * text and the tags, with the media type {@code application/merge-patch+json} or {@code application/json}, and its
 * response is the same as the response of the change of the full invoker. The JSONPath of an error is the path in the
 * JSON form of the full invoker for each of the 3 changes.
 * <p>
 * The delete of 1 invoker gets the error {@code invoker-not-found} for a key that no invoker has and for the key of an
 * invoker without an access level for the OpenCelium user. The delete of a list takes the body
 * {@code {"keys": ["<invoker key>", ...]}}; a body of another form gets the error {@code invalid-delete-request}. A
 * list with a key that no invoker has, or that the OpenCelium user has no access level on, deletes no invoker and gets
 * the error {@code invoker-not-found}, with these keys in the field {@code keys}. Else a list with an invoker that the
 * OpenCelium user has an access level below {@code delete} on deletes no invoker and gets the error
 * {@code access-denied}, with the keys of these invokers in the field {@code keys}. Else a delete of 1 invoker or of a
 * list that names an invoker that a resource of the current tenant uses, for example a connector, deletes no invoker
 * and gets the status code 409 with the error {@code invoker-in-use}. Its field {@code keys} names each invoker key in
 * use, and the response names no resource, because the resource can belong to another OpenCelium user. The 2 errors of
 * the access come first, so that an OpenCelium user without the access level {@code delete} on an invoker never learns
 * whether a resource uses it. A delete gives the status code 204 without a body.
 */
@RestController
@Tag(name = "Invoker changes", description = "The change and the delete of invokers. A change needs the access level"
		+ " edit on the invoker and the revision number that the HTTP client read. A delete needs the access level"
		+ " delete.")
class InvokerEditController {

	private static final String PATH = ApiPath.PREFIX + "/invokers";

	private static final String KEY_PATH = PATH + "/{key}";

	private static final String OPERATION_PATH = KEY_PATH + "/operations/{id}";

	private static final String DELETE_PATH = PATH + "/delete";

	/** The media type of a JSON merge patch, which a change of some parts also accepts besides JSON. */
	private static final MediaType MERGE_PATCH_JSON = MediaType.parseMediaType("application/merge-patch+json");

	private static final Log log = LogFactory.getLog(InvokerEditController.class);

	private final InvokerService invokers;

	private final InvokerChangeService changes;

	InvokerEditController(InvokerService invokers, InvokerChangeService changes) {
		this.invokers = invokers;
		this.changes = changes;
	}

	/**
	 * The change of the full invoker: the body is the JSON form of the invoker, and the header {@code If-Match} gives
	 * the revision number that the HTTP client read. The method does not read the body, and the media type tells only
	 * whether the body is JSON: the service examines the revision number first and reads the body after it, so a body
	 * error does not show when the revision number is old.
	 * <p>
	 * An unexpected error of the change gets the error response {@code change-failed}. The log line and the response name
	 * no value of the body, because the text of an exception can hold one: the log line holds only the class of the
	 * exception.
	 */
	@InUserLine
	@PutMapping(KEY_PATH)
	@io.swagger.v3.oas.annotations.Operation(summary = "Change an invoker",
			description = "Replaces the invoker with the JSON form of the body. The response is the JSON form of the"
					+ " changed invoker.",
			requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
					description = "The JSON form of the full invoker.",
					content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
							schema = @Schema(implementation = InvokerApiDocs.InvokerForm.class))))
	@Parameter(name = HttpHeaders.IF_MATCH, in = ParameterIn.HEADER, required = true,
			schema = @Schema(type = "string"), description = "The revision number that the HTTP client read, as the"
					+ " strong entity tag of the header ETag of the read, for example \"7\". The value * is not"
					+ " permitted.")
	@ApiResponse(responseCode = "200", description = "Core keeps the change: the JSON form of the changed invoker."
			+ " The header ETag is the next revision number.",
			content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
					schema = @Schema(implementation = InvokerApiDocs.InvokerForm.class)))
	@ApiResponse(responseCode = "400", description = "invalid-change-body: the body is not 1 JSON object."
			+ " invalid-invoker: the changed invoker breaks the invoker format. The field errors names each error with"
			+ " the JSONPath of its part in the JSON form of the full invoker.",
			content = @Content(mediaType = ApiDocs.PROBLEM_JSON,
					schema = @Schema(allOf = { ApiProblem.class, InvokerApiDocs.CheckErrors.class })))
	@ApiResponse(responseCode = "403", description = "access-denied: the OpenCelium user has an access level below"
			+ " edit on the invoker.")
	@ApiResponse(responseCode = "404", description = "invoker-not-found: no invoker has the key, or the OpenCelium user"
			+ " has no access level on it.")
	@ApiResponse(responseCode = "409", description = "invoker-name-in-use: another invoker of the owner has the new"
			+ " invoker name. The comparison is not case-sensitive.")
	@ApiResponse(responseCode = "412", description = "revision-mismatch: the header If-Match is not the revision number"
			+ " of the invoker. Another write changed the invoker, or the header is wrong. Read the invoker again.")
	@ApiResponse(responseCode = "413", description = "invoker-too-large: the body is larger than the setting "
			+ InvokerConfig.MAX_SIZE_MB + ".")
	@ApiResponse(responseCode = "415", description = "unsupported-media-type: the body has another media type.")
	@ApiResponse(responseCode = "428", description = "revision-required: the request has no header If-Match, or the"
			+ " header is *.")
	@ApiResponse(responseCode = "500", description = "change-failed: the change ended with an unexpected error. Read"
			+ " the invoker again to see whether core kept the change.")
	@ApiResponse(responseCode = "503", description = InvokerError.BUSY_TEXT)
	ResponseEntity<?> change(@AuthenticationPrincipal UserPrincipal principal, 
			@Parameter(description = "The invoker key.") @PathVariable String key,
			@Parameter(hidden = true) @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) String ifMatch,
			@Parameter(hidden = true) @RequestHeader(name = HttpHeaders.CONTENT_TYPE, required = false) String contentType,
			@Parameter(hidden = true) InputStream body) {
		return answer(() -> changes.change(principal, key, IfMatch.of(ifMatch),
				hasMediaType(contentType, MediaType.APPLICATION_JSON), body), InvokerJsonForm::of);
	}

	/**
	 * The change of 1 operation: the path names the operation ID, and the body is the JSON form of the operation. The
	 * response body is the JSON form of the changed operation. The method follows the rules of
	 * {@link #change(UserPrincipal, String, String, String, InputStream)}.
	 */
	@InUserLine
	@PutMapping(OPERATION_PATH)
	@io.swagger.v3.oas.annotations.Operation(summary = "Change an operation of an invoker",
			description = "Replaces 1 operation of the invoker with the JSON form of the body. The operation ID stays."
					+ " The response is the JSON form of the changed operation.",
			requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
					description = "The JSON form of the operation.",
					content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
							schema = @Schema(implementation = InvokerApiDocs.OperationForm.class))))
	@Parameter(name = HttpHeaders.IF_MATCH, in = ParameterIn.HEADER, required = true,
			schema = @Schema(type = "string"), description = "The revision number that the HTTP client read, as the"
					+ " strong entity tag of the header ETag of the read, for example \"7\". The value * is not"
					+ " permitted.")
	@ApiResponse(responseCode = "200", description = "Core keeps the change: the JSON form of the changed operation."
			+ " The header ETag is the next revision number.",
			content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
					schema = @Schema(implementation = InvokerApiDocs.OperationForm.class)))
	@ApiResponse(responseCode = "400", description = "invalid-change-body: the body is not 1 JSON object."
			+ " operation-id-mismatch: the operation ID in the body is not the operation ID in the path."
			+ " invalid-invoker: the changed invoker breaks the invoker format. The field errors names each error with"
			+ " the JSONPath of its part in the JSON form of the full invoker.",
			content = @Content(mediaType = ApiDocs.PROBLEM_JSON,
					schema = @Schema(allOf = { ApiProblem.class, InvokerApiDocs.CheckErrors.class })))
	@ApiResponse(responseCode = "403", description = "access-denied: the OpenCelium user has an access level below"
			+ " edit on the invoker.")
	@ApiResponse(responseCode = "404", description = "invoker-not-found: no invoker has the key, or the OpenCelium user"
			+ " has no access level on it. operation-not-found: the invoker has no operation with the"
			+ " operation ID.")
	@ApiResponse(responseCode = "412", description = "revision-mismatch: the header If-Match is not the revision number"
			+ " of the invoker. Another write changed the invoker, or the header is wrong. Read the invoker again.")
	@ApiResponse(responseCode = "413", description = "invoker-too-large: the body is larger than the setting "
			+ InvokerConfig.MAX_SIZE_MB + ".")
	@ApiResponse(responseCode = "415", description = "unsupported-media-type: the body has another media type.")
	@ApiResponse(responseCode = "428", description = "revision-required: the request has no header If-Match, or the"
			+ " header is *.")
	@ApiResponse(responseCode = "500", description = "change-failed: the change ended with an unexpected error. Read"
			+ " the invoker again to see whether core kept the change.")
	@ApiResponse(responseCode = "503", description = InvokerError.BUSY_TEXT)
	ResponseEntity<?> changeOperation(@AuthenticationPrincipal UserPrincipal principal, 
			@Parameter(description = "The invoker key.") @PathVariable String key,
			@Parameter(description = "The operation ID.") @PathVariable("id") String operationId,
			@Parameter(hidden = true) @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) String ifMatch,
			@Parameter(hidden = true) @RequestHeader(name = HttpHeaders.CONTENT_TYPE, required = false) String contentType,
			@Parameter(hidden = true) InputStream body) {
		return answer(() -> changes.changeOperation(principal, key, operationId, IfMatch.of(ifMatch),
				hasMediaType(contentType, MediaType.APPLICATION_JSON), body),
				invoker -> InvokerJsonForm.of(operationOf(invoker, operationId)));
	}

	/**
	 * The change of some parts: the body is a JSON merge patch of the name, the description, the hint, the license text
	 * and the tags. The method follows the rules of {@link #change(UserPrincipal, String, String, String, InputStream)}.
	 */
	@InUserLine
	@PatchMapping(KEY_PATH)
	@io.swagger.v3.oas.annotations.Operation(summary = "Change some parts of an invoker",
			description = "A JSON merge patch of the name, the description, the hint, the license and the tags. A field"
					+ " with null removes the part, except the name. The response is the JSON form of the changed"
					+ " invoker.",
			requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
					description = "The parts that change.",
					content = { @Content(mediaType = InvokerApiDocs.MERGE_PATCH_JSON,
							schema = @Schema(implementation = PatchForm.class)),
							@Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
									schema = @Schema(implementation = PatchForm.class)) }))
	@Parameter(name = HttpHeaders.IF_MATCH, in = ParameterIn.HEADER, required = true,
			schema = @Schema(type = "string"), description = "The revision number that the HTTP client read, as the"
					+ " strong entity tag of the header ETag of the read, for example \"7\". The value * is not"
					+ " permitted.")
	@ApiResponse(responseCode = "200", description = "Core keeps the change: the JSON form of the changed invoker."
			+ " The header ETag is the next revision number.",
			content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
					schema = @Schema(implementation = InvokerApiDocs.InvokerForm.class)))
	@ApiResponse(responseCode = "400", description = "invalid-change-body: the body is not 1 JSON object, it has"
			+ " another field, or the name is null."
			+ " invalid-invoker: the changed invoker breaks the invoker format. The field errors names each error with"
			+ " the JSONPath of its part in the JSON form of the full invoker.",
			content = @Content(mediaType = ApiDocs.PROBLEM_JSON,
					schema = @Schema(allOf = { ApiProblem.class, InvokerApiDocs.CheckErrors.class })))
	@ApiResponse(responseCode = "403", description = "access-denied: the OpenCelium user has an access level below"
			+ " edit on the invoker.")
	@ApiResponse(responseCode = "404", description = "invoker-not-found: no invoker has the key, or the OpenCelium user"
			+ " has no access level on it.")
	@ApiResponse(responseCode = "409", description = "invoker-name-in-use: another invoker of the owner has the new"
			+ " invoker name. The comparison is not case-sensitive.")
	@ApiResponse(responseCode = "412", description = "revision-mismatch: the header If-Match is not the revision number"
			+ " of the invoker. Another write changed the invoker, or the header is wrong. Read the invoker again.")
	@ApiResponse(responseCode = "413", description = "invoker-too-large: the body is larger than the setting "
			+ InvokerConfig.MAX_SIZE_MB + ".")
	@ApiResponse(responseCode = "415", description = "unsupported-media-type: the body has another media type.")
	@ApiResponse(responseCode = "428", description = "revision-required: the request has no header If-Match, or the"
			+ " header is *.")
	@ApiResponse(responseCode = "500", description = "change-failed: the change ended with an unexpected error. Read"
			+ " the invoker again to see whether core kept the change.")
	@ApiResponse(responseCode = "503", description = InvokerError.BUSY_TEXT)
	ResponseEntity<?> patch(@AuthenticationPrincipal UserPrincipal principal, 
			@Parameter(description = "The invoker key.") @PathVariable String key,
			@Parameter(hidden = true) @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) String ifMatch,
			@Parameter(hidden = true) @RequestHeader(name = HttpHeaders.CONTENT_TYPE, required = false) String contentType,
			@Parameter(hidden = true) InputStream body) {
		return answer(() -> changes.patch(principal, key, IfMatch.of(ifMatch),
				hasMediaType(contentType, MERGE_PATCH_JSON, MediaType.APPLICATION_JSON), body), InvokerJsonForm::of);
	}

	/**
	 * Runs the change and gives its response, also the form of a change that core kept. An unexpected error of the
	 * change, or of the form of its response, is the response {@code change-failed}. Only the refusal of the access
	 * control, which the result holds, leaves the handling of that error: the access-denied handler of the security
	 * chain writes its response.
	 *
	 * @param changed the JSON form of the changed invoker, or of a part of it, for a result that core kept
	 * @throws ResourceAccessDeniedException for a change that the access control refused
	 */
	private static ResponseEntity<?> answer(ChangeCall change, Function<Invoker, Map<String, Object>> changed) {
		try {
			return respond(change.run(), changed);
		}
		catch (ResourceAccessDeniedException refusal) {
			throw refusal;
		}
		catch (IOException | RuntimeException failure) {
			return failed(failure);
		}
	}

	/**
	 * @param changed the JSON form of the changed invoker, or of a part of it, for a result that core kept
	 * @throws ResourceAccessDeniedException for a change that the access control refused: the access-denied handler of
	 *                                       the security chain writes the response
	 */
	private static ResponseEntity<?> respond(ChangeResult result, Function<Invoker, Map<String, Object>> changed) {
		return switch (result) {
			case ChangeResult.Changed kept -> ResponseEntity.ok()
				.eTag(strongEntityTag(kept.revision()))
				.body(new ChangedForm(changed.apply(kept.invoker())));
			case ChangeResult.Invalid invalid -> InvokerError.INVALID_INVOKER
				.responseWithErrors(invalid.errors().stream().map(InvokerJsonForm::errorField).toList());
			case ChangeResult.Refused refused -> refused.error().response();
			case ChangeResult.Denied denied -> throw denied.refusal();
		};
	}

	/** The call of 1 change of the service, with the checked exception of the read of its body. */
	@FunctionalInterface
	private interface ChangeCall {

		ChangeResult run() throws IOException;

	}

	/** The log line holds only the class of the exception, because the text of an exception can hold a value. */
	private static ResponseEntity<?> failed(Exception failure) {
		log.error("The change of an invoker failed with an exception of the class " + failure.getClass().getName()
				+ ".");
		return InvokerError.CHANGE_FAILED.response();
	}

	/** The operation with the operation ID: a change that core kept has it, because the check needs the ID. */
	private static Operation operationOf(Invoker invoker, String operationId) {
		return invoker.operations()
			.stream()
			.filter(operation -> operationId.equals(operation.id()))
			.findFirst()
			.orElseThrow();
	}

	/**
	 * A media type with a parameter, for example a character set, has the same type and subtype. A media type that is
	 * not valid has none of the accepted ones.
	 */
	private static boolean hasMediaType(String contentType, MediaType... accepted) {
		try {
			MediaType type = contentType == null ? null : MediaType.parseMediaType(contentType);
			return Arrays.stream(accepted).anyMatch(each -> each.equalsTypeAndSubtype(type));
		}
		catch (InvalidMediaTypeException ex) {
			return false;
		}
	}

	/** Spring keeps a value that starts and ends with a quote as it is, so the header gets exactly this text. */
	private static String strongEntityTag(long revision) {
		return "\"" + revision + "\"";
	}

	@DeleteMapping(KEY_PATH)
	@io.swagger.v3.oas.annotations.Operation(summary = "Delete an invoker",
			description = "Deletes 1 invoker. It needs the access level delete. Core does not delete an invoker that a"
					+ " connector uses.")
	@ApiResponse(responseCode = "204", description = "The invoker is deleted.")
	@ApiResponse(responseCode = "403", description = "access-denied: the OpenCelium user has an access level below"
			+ " delete on the invoker.")
	@ApiResponse(responseCode = "404", description = "invoker-not-found: no invoker has the key, or the OpenCelium user"
			+ " has no access level on it.")
	@ApiResponse(responseCode = "409", description = "invoker-in-use: a connector uses the invoker, also a connector of"
			+ " another OpenCelium user. The field keys has the invoker key. Core deletes nothing.")
	ResponseEntity<?> delete(@AuthenticationPrincipal UserPrincipal principal, 
			@Parameter(description = "The invoker key.") @PathVariable String key) {
		return invokers.delete(principal, key) ? ResponseEntity.noContent().build()
				: InvokerError.INVOKER_NOT_FOUND.response();
	}

	/**
	 * The method reads the body itself, as the download does: a body that is not a delete request gets the error
	 * response, whatever its media type is.
	 */
	@PostMapping(DELETE_PATH)
	@io.swagger.v3.oas.annotations.Operation(summary = "Delete a list of invokers",
			description = "Deletes each invoker of the list, or none: a refusal of 1 invoker deletes no invoker. Each"
					+ " invoker needs the access level delete, and a connector must not use it. Core reads the body"
					+ " whatever its media type is.",
			requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
					description = "The invokers to delete.",
					content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
							schema = @Schema(implementation = DeleteForm.class))))
	@ApiResponse(responseCode = "204", description = "Each invoker of the list is deleted. An invoker whose access"
			+ " level drops below delete during the request stays as it is, and core deletes the others.")
	@ApiResponse(responseCode = "400", description = "invalid-delete-request: the body is not {\"keys\": [...]} with 1"
			+ " to " + InvokerConfig.MAX_DELETE_KEYS + " invoker keys.")
	@ApiResponse(responseCode = "403", description = "access-denied: the OpenCelium user has an access level below"
			+ " delete on an invoker of the list. The field keys names these invokers.")
	@ApiResponse(responseCode = "404", description = "invoker-not-found: no invoker has a key of the list, or the"
			+ " OpenCelium user has no access level on it. The field keys names these keys.")
	@ApiResponse(responseCode = "409", description = "invoker-in-use: a connector uses an invoker of the list, also a"
			+ " connector of another OpenCelium user. The field keys names each invoker in use, and no connector."
			+ " Core deletes no invoker of the list.")
	ResponseEntity<?> deleteList(@AuthenticationPrincipal UserPrincipal principal,
			@Parameter(hidden = true) InputStream body) throws IOException {
		Optional<DeleteRequest> request = DeleteRequest.read(body);
		if (request.isEmpty()) {
			return InvokerError.INVALID_DELETE_REQUEST.response();
		}
		List<String> unknown = invokers.deleteMany(principal, request.get().keys());
		return unknown.isEmpty() ? ResponseEntity.noContent().build()
				: InvokerError.INVOKER_NOT_FOUND.response(unknown);
	}

	/**
	 * The response of a delete that the service refused because a resource uses an invoker of the request: the status
	 * code 409 with each invoker key in use.
	 */
	@ExceptionHandler(InvokerInUseException.class)
	ResponseEntity<?> invokerInUse(InvokerInUseException refusal) {
		return InvokerError.INVOKER_IN_USE.response(refusal.keys());
	}

	/**
	 * The JSON form of the changed invoker, or of the changed operation, as the body of a response: the fields of the map
	 * are the JSON object. It is no bare map, because Spring writes the text form of a body to the log, and the JSON form
	 * holds the values of the body, which can be credentials.
	 *
	 * @param form the fields of the JSON object
	 */
	record ChangedForm(@JsonValue Map<String, Object> form) {

		@Override
		public String toString() {
			return "ChangedForm[form=present]";
		}

	}

	/**
	 * The form of the body of a change of some parts in the OpenAPI document; the endpoint reads the body as a JSON merge
	 * patch.
	 *
	 * @param name        the invoker name
	 * @param description the description
	 * @param hint        the hint
	 * @param license     the license text
	 * @param tags        the tags
	 */
	@Schema(name = "InvokerPatch", description = "The parts of an invoker that change. A field that is not in the body"
			+ " stays as it is.")
	record PatchForm(@Schema(description = "The new invoker name. It cannot be null.") String name,
			@Schema(description = "The new description, or null to remove it.") String description,
			@Schema(description = "The new hint, or null to remove it.") String hint,
			@Schema(description = "The new license text, or null to remove it.") String license,
			@Schema(description = "The new tags, or null to remove them.") List<String> tags) {

	}

	/**
	 * The form of the body of a delete of a list in the OpenAPI document; the endpoint reads the body as a
	 * {@link DeleteRequest}.
	 *
	 * @param keys the invoker keys
	 */
	@Schema(name = "InvokerDelete", description = "The invokers of a delete.")
	record DeleteForm(@ArraySchema(minItems = 1, maxItems = InvokerConfig.MAX_DELETE_KEYS,
			arraySchema = @Schema(description = "The invoker keys.")) List<String> keys) {

	}

}
