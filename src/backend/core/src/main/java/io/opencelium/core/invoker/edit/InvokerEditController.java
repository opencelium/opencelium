package io.opencelium.core.invoker.edit;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Optional;

import org.springframework.http.HttpHeaders;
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
import io.opencelium.core.invoker.InvokerError;
import io.opencelium.core.invoker.store.InvokerService;

/**
 * The endpoints that remove the invokers of an OpenCelium user. Each endpoint makes 1 call of {@link InvokerService},
 * which holds the rules, and gives the status code 204 without a body when the invokers are deleted. A session JWT is
 * sufficient.
 * <p>
 * The delete of 1 invoker gets the error {@code invoker-not-found} for a key that no invoker has and for the key of the
 * invoker of another owner. The delete of a list takes the body {@code {"keys": ["<invoker key>", ...]}}; a body of
 * another form gets the error {@code invalid-delete-request}. A list with a key that no invoker of the OpenCelium user
 * has deletes no invoker and gets the error {@code invoker-not-found}, with the unknown keys in the field
 * {@code keys}, the same as for a key of the invoker of another owner.
 */
@RestController
class InvokerEditController {

	private static final String PATH = ApiPath.PREFIX + "/invokers";

	private static final String KEY_PATH = PATH + "/{key}";

	private static final String DELETE_PATH = PATH + "/delete";

	private final InvokerService invokers;

	InvokerEditController(InvokerService invokers) {
		this.invokers = invokers;
	}

	/**
	 * The change of the full invoker: the body is the JSON form of the invoker, and the header {@code If-Match} gives
	 * the revision number that the HTTP client read.
	 */
	@PutMapping(KEY_PATH)
	ResponseEntity<?> change(@AuthenticationPrincipal UserPrincipal principal, @PathVariable String key,
			@RequestHeader HttpHeaders headers, InputStream body) {
		throw new UnsupportedOperationException("The change of an invoker is not implemented yet.");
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

}
