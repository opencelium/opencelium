package io.opencelium.core.user.admin;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;

/**
 * The error responses of the endpoints of the management of the OpenCelium users. Each has the problem-details form of
 * RFC 9457 with the extra field {@value #CODE_FIELD}: the HTTP client reads the code, not the text. The text of an
 * error is fixed, so a response never repeats a value of the request: a username can be an email. The error
 * {@code invalid-user} has the more field {@value #ERRORS_FIELD}, with 1 item for each field of the body that breaks a
 * rule. No response shows a password.
 */
enum UserAdminError {

	/**
	 * The body is not 1 JSON object of the fields of the make or of the change, a field has the wrong JSON type, or the
	 * body is larger than the limit of the body.
	 */
	BAD_REQUEST(HttpStatus.BAD_REQUEST, "bad-request",
			"The body must be 1 JSON object with the fields of the OpenCelium user."),

	/** A field of the body breaks a rule. The field {@value #ERRORS_FIELD} lists each one. */
	INVALID_USER(HttpStatus.BAD_REQUEST, "invalid-user",
			"A field of the OpenCelium user breaks a rule. The field errors lists each field."),

	/** Another OpenCelium user has the username as its username or its email. */
	USERNAME_TAKEN(HttpStatus.CONFLICT, "username-taken",
			"Another OpenCelium user has this username as its username or its email."),

	/** Another OpenCelium user has the email as its email or its username. */
	EMAIL_TAKEN(HttpStatus.CONFLICT, "email-taken",
			"Another OpenCelium user has this email as its email or its username."),

	/** The current tenant has no OpenCelium user with the user ID of the path. */
	USER_NOT_FOUND(HttpStatus.NOT_FOUND, "user-not-found", "The tenant has no OpenCelium user with this user ID."),

	/** The change would leave the tenant without an unlocked OpenCelium user with the role ADMIN. */
	LAST_ADMIN(HttpStatus.CONFLICT, "last-admin",
			"The tenant must keep 1 unlocked OpenCelium user with the role ADMIN."),

	/** The roles of the OpenCelium user come from the groups of its person at each login. */
	MAPPED_ROLES(HttpStatus.CONFLICT, "mapped-roles",
			"The login of the OpenCelium user sets its roles from role mapping: an admin cannot change them."),

	/** The OpenCelium user has no password in core, or a link to an LDAP directory or to an IdP: it logs in there. */
	NOT_LOCAL_USER(HttpStatus.CONFLICT, "not-local-user",
			"The OpenCelium user has no password in core: it logs in with an LDAP directory or at an IdP."),

	/** An admin deletes itself. */
	OWN_DELETE(HttpStatus.BAD_REQUEST, "own-delete", "An OpenCelium user cannot delete itself."),

	/**
	 * The new owner is no OpenCelium user of the tenant, or it is the OpenCelium user that the request deletes, or a
	 * delete of it has started.
	 */
	UNKNOWN_NEW_OWNER(HttpStatus.BAD_REQUEST, "unknown-new-owner",
			"The new owner must be an OpenCelium user of the tenant that is not deleted and is not the OpenCelium user to"
					+ " delete.");

	static final String CODE_FIELD = "code";

	static final String ERRORS_FIELD = "errors";

	private final HttpStatus status;

	private final String code;

	private final String detail;

	UserAdminError(HttpStatus status, String code, String detail) {
		this.status = status;
		this.code = code;
		this.detail = detail;
	}

	/** The response with a new problem detail: a problem detail is mutable, so no response shares one. */
	ResponseEntity<ProblemDetail> response() {
		return ResponseEntity.status(status).body(problem());
	}

	/**
	 * The response as {@link #response()} gives it, with the more field {@value #ERRORS_FIELD}.
	 *
	 * @param errors each field of the body that breaks a rule
	 */
	ResponseEntity<ProblemDetail> responseWithErrors(List<FieldError> errors) {
		ProblemDetail problem = problem();
		problem.setProperty(ERRORS_FIELD, errors.stream().map(Item::of).toList());
		return ResponseEntity.status(status).body(problem);
	}

	private ProblemDetail problem() {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
		problem.setProperty(CODE_FIELD, code);
		return problem;
	}

	/**
	 * 1 item of the field {@value #ERRORS_FIELD}: the name of a field of the body and a fixed problem code, never a value
	 * of the body.
	 *
	 * @param field   the name of the field of the body that breaks a rule
	 * @param problem the problem code
	 */
	@JsonInclude(JsonInclude.Include.ALWAYS)
	@Schema(name = "UserErrorItem", description = "1 field of the body of a make or of a change that breaks a rule. The"
			+ " item has the name of the field and never a value of the body.")
	record Item(@Schema(description = "The name of the field of the body that breaks a rule: username, email, roles or"
			+ " locked.") String field,
			@Schema(description = "The problem code: missing-field, outside-limits, whitespace, control-character,"
					+ " wrong-form or unknown-role.") String problem) {

		static Item of(FieldError error) {
			return new Item(error.field(), error.problem().code());
		}

	}

	/**
	 * The more field of the error {@code invalid-user} in the OpenAPI document; no endpoint returns this type.
	 *
	 * @param errors each field of the body that breaks a rule
	 */
	@Schema(name = "UserErrors", description = "The more field of the error invalid-user.")
	record Errors(@Schema(description = "Only in the error invalid-user: each field of the body that breaks a rule,"
			+ " with its problem.") List<Item> errors) {

	}

}
