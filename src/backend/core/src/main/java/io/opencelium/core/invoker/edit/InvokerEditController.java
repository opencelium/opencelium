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
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import io.opencelium.common.invoker.Invoker;
import io.opencelium.common.invoker.Operation;
import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.authz.ResourceAccessDeniedException;
import io.opencelium.core.config.ApiPath;
import io.opencelium.core.invoker.CheckError;
import io.opencelium.core.invoker.ErrorField;
import io.opencelium.core.invoker.InvokerError;
import io.opencelium.core.invoker.json.InvokerJsonForm;
import io.opencelium.core.invoker.store.InvokerService;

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
 * {@code access-denied}, with the keys of these invokers in the field {@code keys}. A delete gives the status code 204
 * without a body.
 */
@RestController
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
	@PutMapping(KEY_PATH)
	ResponseEntity<?> change(@AuthenticationPrincipal UserPrincipal principal, @PathVariable String key,
			@RequestHeader HttpHeaders headers, InputStream body) {
		return answer(() -> changes.change(principal, key, ifMatch(headers),
				hasMediaType(headers, MediaType.APPLICATION_JSON), body), InvokerJsonForm::of);
	}

	/**
	 * The change of 1 operation: the path names the operation ID, and the body is the JSON form of the operation. The
	 * response body is the JSON form of the changed operation. The method follows the rules of
	 * {@link #change(UserPrincipal, String, HttpHeaders, InputStream)}.
	 */
	@PutMapping(OPERATION_PATH)
	ResponseEntity<?> changeOperation(@AuthenticationPrincipal UserPrincipal principal, @PathVariable String key,
			@PathVariable("id") String operationId, @RequestHeader HttpHeaders headers, InputStream body) {
		return answer(() -> changes.changeOperation(principal, key, operationId, ifMatch(headers),
				hasMediaType(headers, MediaType.APPLICATION_JSON), body),
				invoker -> InvokerJsonForm.of(operationOf(invoker, operationId)));
	}

	/**
	 * The change of some parts: the body is a JSON merge patch of the name, the description, the hint, the license text
	 * and the tags. The method follows the rules of {@link #change(UserPrincipal, String, HttpHeaders, InputStream)}.
	 */
	@PatchMapping(KEY_PATH)
	ResponseEntity<?> patch(@AuthenticationPrincipal UserPrincipal principal, @PathVariable String key,
			@RequestHeader HttpHeaders headers, InputStream body) {
		return answer(() -> changes.patch(principal, key, ifMatch(headers),
				hasMediaType(headers, MERGE_PATCH_JSON, MediaType.APPLICATION_JSON), body), InvokerJsonForm::of);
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
				.responseWithErrors(invalid.errors().stream().map(InvokerEditController::errorField).toList());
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

	/** The header {@code If-Match} as 1 value: a request with 2 header lines has the same meaning as a list in 1 line. */
	private static IfMatch ifMatch(HttpHeaders headers) {
		List<String> values = headers.get(HttpHeaders.IF_MATCH);
		return IfMatch.of(values == null ? null : String.join(", ", values));
	}

	/**
	 * A media type with a parameter, for example a character set, has the same type and subtype. A media type that is
	 * not valid has none of the accepted ones.
	 */
	private static boolean hasMediaType(HttpHeaders headers, MediaType... accepted) {
		try {
			MediaType type = headers.getContentType();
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

	/** An error of the check with the JSONPath of its part in the JSON form of the full invoker, and no line number. */
	private static ErrorField errorField(CheckError error) {
		return new ErrorField(null, error.path() == null ? null : InvokerJsonForm.jsonPath(error.path()),
				error.code().code(), error.code().message());
	}

	@DeleteMapping(KEY_PATH)
	ResponseEntity<?> delete(@AuthenticationPrincipal UserPrincipal principal, @PathVariable String key) {
		return invokers.delete(principal, key) ? ResponseEntity.noContent().build()
				: InvokerError.INVOKER_NOT_FOUND.response();
	}

	/**
	 * The method reads the body itself, as the download does: a body that is not a delete request gets the error
	 * response, whatever its media type is.
	 */
	@PostMapping(DELETE_PATH)
	ResponseEntity<?> deleteList(@AuthenticationPrincipal UserPrincipal principal, InputStream body)
			throws IOException {
		Optional<DeleteRequest> request = DeleteRequest.read(body);
		if (request.isEmpty()) {
			return InvokerError.INVALID_DELETE_REQUEST.response();
		}
		List<String> unknown = invokers.deleteMany(principal, request.get().keys());
		return unknown.isEmpty() ? ResponseEntity.noContent().build()
				: InvokerError.INVOKER_NOT_FOUND.response(unknown);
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

}
