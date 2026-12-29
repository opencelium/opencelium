package io.opencelium.core.user.admin;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;

enum UserAdminError {

	BAD_REQUEST(HttpStatus.BAD_REQUEST, "bad-request",
			"The body must be 1 JSON object with the fields of the OpenCelium user."),

	INVALID_USER(HttpStatus.BAD_REQUEST, "invalid-user",
			"A field of the OpenCelium user breaks a rule. The field errors lists each field."),

	USERNAME_TAKEN(HttpStatus.CONFLICT, "username-taken",
			"Another OpenCelium user has this username as its username or its email."),

	EMAIL_TAKEN(HttpStatus.CONFLICT, "email-taken",
			"Another OpenCelium user has this email as its email or its username."),

	USER_NOT_FOUND(HttpStatus.NOT_FOUND, "user-not-found", "The tenant has no OpenCelium user with this user ID."),

	LAST_ADMIN(HttpStatus.CONFLICT, "last-admin",
			"The tenant must keep 1 unlocked OpenCelium user with the role ADMIN."),

	MAPPED_ROLES(HttpStatus.CONFLICT, "mapped-roles",
			"The login of the OpenCelium user sets its roles from role mapping: an admin cannot change them."),

	NOT_LOCAL_USER(HttpStatus.CONFLICT, "not-local-user",
			"The OpenCelium user has no password in core: it logs in with an LDAP directory or at an IdP."),

	OWN_DELETE(HttpStatus.BAD_REQUEST, "own-delete", "An OpenCelium user cannot delete itself."),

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

	ResponseEntity<ProblemDetail> response() {
		return ResponseEntity.status(status).body(problem());
	}

	ResponseEntity<ProblemDetail> responseWithErrors(List<FieldError> errors) {
		ProblemDetail problem = problem();
		problem.setProperty(ERRORS_FIELD, errors.stream().map(Item::of).toList());
		return ResponseEntity.status(status).body(problem);
	}

	/** A problem detail is mutable, so each response gets its own. */
	private ProblemDetail problem() {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
		problem.setProperty(CODE_FIELD, code);
		return problem;
	}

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

	@Schema(name = "UserErrors", description = "The more field of the error invalid-user.")
	record Errors(@Schema(description = "Only in the error invalid-user: each field of the body that breaks a rule,"
			+ " with its problem.") List<Item> errors) {

	}

}
