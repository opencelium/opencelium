package io.opencelium.core.invoker.edit;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.fasterxml.jackson.annotation.JsonValue;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.InvalidMediaTypeException;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.config.ApiPath;
import io.opencelium.core.invoker.CheckError;
import io.opencelium.core.invoker.ErrorField;
import io.opencelium.core.invoker.InvokerError;
import io.opencelium.core.invoker.json.InvokerJsonForm;
import io.opencelium.core.invoker.store.InvokerService;

/**
 * The endpoints that change and remove the invokers of an OpenCelium user. Each endpoint makes 1 call of a service, which
 * holds the rules, and changes the result into a response. A session JWT is sufficient.
 * <p>
 * The change of the full invoker takes the JSON form of the invoker as its body and the revision number that the HTTP
 * client read in the header {@code If-Match}, for example {@code "7"}. The response has the status code 200, the JSON
 * form of the changed invoker, and the next revision number in the header {@code ETag}. A change that core refuses gets
 * the error of the refusal, and a JSON form that breaks the check gets the error {@code invalid-invoker} with the field
 * {@code errors}: 1 item for each error, with the JSONPath of its part, its code and its message, and no line number.
 * <p>
 * The delete of 1 invoker gets the error {@code invoker-not-found} for a key that no invoker has and for the key of the
 * invoker of another owner. The delete of a list takes the body {@code {"keys": ["<invoker key>", ...]}}; a body of
 * another form gets the error {@code invalid-delete-request}. A list with a key that no invoker of the OpenCelium user
 * has deletes no invoker and gets the error {@code invoker-not-found}, with the unknown keys in the field
 * {@code keys}, the same as for a key of the invoker of another owner. A delete gives the status code 204 without a
 * body.
 */
@RestController
class InvokerEditController {

	private static final String PATH = ApiPath.PREFIX + "/invokers";

	private static final String KEY_PATH = PATH + "/{key}";

	private static final String DELETE_PATH = PATH + "/delete";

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
		try {
			return switch (changes.change(principal, key, ifMatch(headers), isJson(headers), body)) {
				case ChangeResult.Changed changed -> ResponseEntity.ok()
					.eTag(strongEntityTag(changed.revision()))
					.body(new ChangedInvoker(InvokerJsonForm.of(changed.invoker())));
				case ChangeResult.Invalid invalid -> InvokerError.INVALID_INVOKER
					.responseWithErrors(invalid.errors().stream().map(InvokerEditController::errorField).toList());
				case ChangeResult.Refused refused -> refused.error().response();
			};
		}
		catch (IOException | RuntimeException failure) {
			log.error("The change of an invoker failed with an exception of the class " + failure.getClass().getName()
					+ ".");
			return InvokerError.CHANGE_FAILED.response();
		}
	}

	/** The header {@code If-Match} as 1 value: a request with 2 header lines has the same meaning as a list in 1 line. */
	private static IfMatch ifMatch(HttpHeaders headers) {
		List<String> values = headers.get(HttpHeaders.IF_MATCH);
		return IfMatch.of(values == null ? null : String.join(", ", values));
	}

	/** A media type with a parameter, for example a character set, is also JSON. A media type that is not valid is not. */
	private static boolean isJson(HttpHeaders headers) {
		try {
			return MediaType.APPLICATION_JSON.equalsTypeAndSubtype(headers.getContentType());
		}
		catch (InvalidMediaTypeException ex) {
			return false;
		}
	}

	/** Spring keeps a value that starts and ends with a quote as it is, so the header gets exactly this text. */
	private static String strongEntityTag(long revision) {
		return "\"" + revision + "\"";
	}

	/** An error of the check with the JSONPath of its part in the body, and no line number. */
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
	 * The JSON form of the changed invoker as the body of a response: the fields of the map are the JSON object. It is no
	 * bare map, because Spring writes the text form of a body to the log, and the JSON form holds the values of the
	 * body, which can be credentials.
	 *
	 * @param invoker the fields of the JSON object of the invoker
	 */
	record ChangedInvoker(@JsonValue Map<String, Object> invoker) {

		@Override
		public String toString() {
			return "ChangedInvoker[invoker=present]";
		}

	}

}
