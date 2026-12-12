package io.opencelium.core.invoker.access;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Locale;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RestController;

import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.config.ApiPath;
import io.opencelium.core.invoker.InvokerError;

/**
 * The endpoints of the access of an invoker. Each makes 1 call of a service, which holds the rules, and changes the
 * result into a response. A session JWT is sufficient, and the access level {@code admin} on the invoker is necessary.
 * <p>
 * The read and the change of 1 ACL entry have the same response, with the status code 200, the field {@code owner} with
 * the username of the owner, and the field {@code entries}: 1 item for each ACL entry, with the field {@code user} and
 * the username, or the field {@code everyone} with the value {@code true}, and the field {@code level} in lower case. An
 * item shows only a username. An invoker key that no invoker has, and the key of an invoker that the OpenCelium user
 * has no access to, give the same response, the error {@code invoker-not-found}. The methods catch no exception: an
 * access level that is too low leaves them as the refusal of the access control, and the access-denied handler of the
 * security chain answers it with the status code 403.
 * <p>
 * The change of 1 ACL entry is a {@code PUT} request with the body {@code {"user": "<username or email>", "level":
 * "<level>"}} or, for each OpenCelium user of the tenant, {@code {"everyone": true, "level": "<level>"}}, and no header
 * {@code If-Match}. The method reads the body itself, whatever its media type is, and the
 * service reads it only after it examined the access, so a body error does not show to an OpenCelium user without
 * access. A request that core refuses gets the error of the refusal with the status code 400 or 404.
 */
@RestController
class InvokerAccessController {

	private static final String ACCESS_PATH = ApiPath.PREFIX + "/invokers/{key}/access";

	private final InvokerAccessService access;

	private final InvokerShareService shares;

	InvokerAccessController(InvokerAccessService access, InvokerShareService shares) {
		this.access = access;
		this.shares = shares;
	}

	@GetMapping(ACCESS_PATH)
	ResponseEntity<?> read(@AuthenticationPrincipal UserPrincipal principal, @PathVariable String key) {
		return access.read(principal, key)
			.<ResponseEntity<?>>map(view -> ResponseEntity.ok(AccessResponse.of(view)))
			.orElseGet(InvokerError.INVOKER_NOT_FOUND::response);
	}

	@PutMapping(ACCESS_PATH)
	ResponseEntity<?> share(@AuthenticationPrincipal UserPrincipal principal, @PathVariable String key,
			InputStream body) throws IOException {
		return switch (shares.share(principal, key, body)) {
			case ShareResult.Shared shared -> ResponseEntity.ok(AccessResponse.of(shared.view()));
			case ShareResult.Refused refused -> refused.error().response();
		};
	}

	/**
	 * The body of the response. Each field is in the body, also {@code owner} when it is {@code null}.
	 *
	 * @param owner   the username of the owner
	 * @param entries the ACL entries
	 */
	@JsonInclude(JsonInclude.Include.ALWAYS)
	record AccessResponse(String owner, List<EntryResponse> entries) {

		static AccessResponse of(AccessView view) {
			return new AccessResponse(view.owner(), view.entries().stream().map(EntryResponse::of).toList());
		}

		/** Without the username: Spring writes the body of a response to the log. */
		@Override
		public String toString() {
			return "AccessResponse[entries=" + entries.size() + "]";
		}

	}

	/**
	 * An ACL entry in the JSON form: {@code user} is only in the item of an entry for 1 OpenCelium user, and
	 * {@code everyone} is only in the item of an entry for each OpenCelium user of the tenant.
	 *
	 * @param user     the username of the OpenCelium user
	 * @param everyone {@code true} for an entry for each OpenCelium user of the tenant
	 * @param level    the access level in lower case
	 */
	record EntryResponse(@JsonInclude(JsonInclude.Include.NON_NULL) String user,
			@JsonInclude(JsonInclude.Include.NON_DEFAULT) boolean everyone, String level) {

		static EntryResponse of(AccessView.Entry entry) {
			return new EntryResponse(entry.user(), entry.everyone(), entry.level().name().toLowerCase(Locale.ROOT));
		}

		/** Without the username: Spring writes the body of a response to the log. */
		@Override
		public String toString() {
			return "EntryResponse[everyone=" + everyone + ", level=" + level + "]";
		}

	}

}
