package io.opencelium.core.auth.account;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import io.opencelium.core.auth.AuthError;
import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.config.ApiPath;

/**
 * The HTTP endpoints of the own account: the change of the own password and the change of the own email. Each endpoint
 * makes 1 call of {@link OwnAccountService}, which holds the rules, and changes the result into a response.
 * {@link OwnAccountRefusals} gives the error response of a refusal, and {@link OwnAccountBodyAdvice} refuses a body that
 * is not valid. Each endpoint acts for the user of the session JWT of the request and needs no role and no permission
 * rule: each OpenCelium user changes its own data. The path part {@code me} names that user.
 */
@RestController
@Tag(name = "Own account", description = "The change of the own password and of the own email of the current local"
		+ " OpenCelium user, with its current password. An OpenCelium user with an LDAP link or an OIDC link cannot use"
		+ " it, and nobody can use it in the cloud mode.")
final class OwnAccountController {

	private static final String BASE = ApiPath.PREFIX + "/users/me";

	static final String PASSWORD_PATH = BASE + "/password";

	static final String EMAIL_PATH = BASE + "/email";

	private final OwnAccountService account;

	OwnAccountController(OwnAccountService account) {
		this.account = account;
	}

	@PutMapping(PASSWORD_PATH)
	@Operation(summary = "Change the own password",
			description = "Changes the password of the current OpenCelium user. The request needs a session JWT and no"
					+ " role. The body has the current password and the new password, each with at most "
					+ AuthError.MAX_LENGTH + " characters. The new password has 12 characters or more, where a"
					+ " character is a Unicode code point, and at most 72 bytes in UTF-8. The change ends each other"
					+ " session of the OpenCelium user and each open TOTP login of it, and keeps the session of the"
					+ " request: its refresh token still gives new tokens. A session JWT of an ended session stays"
					+ " valid until it expires. The old password starts no new login. Core refuses the change for an"
					+ " OpenCelium user with an LDAP link or an OIDC link, and in the cloud mode.")
	@ApiResponse(responseCode = "204", description = "The password is changed. The response has no body.")
	@ApiResponse(responseCode = "400", description = "invalid-credentials: the current password is not correct."
			+ " invalid-password: the new password has fewer than 12 characters or more than 72 bytes in UTF-8."
			+ " bad-request: the body is not JSON, has more than " + AuthError.MAX_BODY_BYTES + " bytes, or has no"
			+ " current password or no new password of at most " + AuthError.MAX_LENGTH + " characters each.")
	@ApiResponse(responseCode = "401", description = "session-ended: the OpenCelium user does not exist any more.")
	@ApiResponse(responseCode = "403", description = "user-locked: the OpenCelium user is locked.")
	@ApiResponse(responseCode = "409", description = "not-local-user: the OpenCelium user has an LDAP link, an OIDC"
			+ " link or no password in core, or core runs in the cloud mode.")
	ResponseEntity<?> changePassword(@AuthenticationPrincipal UserPrincipal principal,
			@Valid @RequestBody OwnPasswordRequest request) {
		return switch (account.changePassword(principal, request.currentPassword(), request.newPassword())) {
			case OwnAccountResult.Changed _ -> ResponseEntity.noContent().build();
			case OwnAccountResult.Refused refused ->
				OwnAccountRefusals.response(PASSWORD_PATH, refused.refusal(), refused.reason());
		};
	}

	@PutMapping(EMAIL_PATH)
	@Operation(summary = "Change the own email",
			description = "Changes the email of the current OpenCelium user. The request needs a session JWT and no"
					+ " role. The body has the current password, with at most " + AuthError.MAX_LENGTH
					+ " characters, and the new email. The email is required: a change cannot remove it. It has the"
					+ " form of an email, and it has no length limit of its own: the body has at most "
					+ AuthError.MAX_BODY_BYTES + " bytes. Core keeps the email in lower case, and the OpenCelium user"
					+ " logs in with it at once. The change ends no session. Core compares the current password"
					+ " before it looks for another OpenCelium user with the email, so a request without the password"
					+ " finds out no email in use. Core refuses the change for an OpenCelium user with an LDAP link or"
					+ " an OIDC link, and in the cloud mode.")
	@ApiResponse(responseCode = "204", description = "The email is changed. The response has no body.")
	@ApiResponse(responseCode = "400", description = "invalid-credentials: the current password is not correct."
			+ " invalid-email: the email has not the form of an email. bad-request: the body is not JSON, has more"
			+ " than " + AuthError.MAX_BODY_BYTES + " bytes, or has no current password of at most "
			+ AuthError.MAX_LENGTH + " characters or no email.")
	@ApiResponse(responseCode = "401", description = "session-ended: the OpenCelium user does not exist any more.")
	@ApiResponse(responseCode = "403", description = "user-locked: the OpenCelium user is locked.")
	@ApiResponse(responseCode = "409", description = "not-local-user: the OpenCelium user has an LDAP link, an OIDC"
			+ " link or no password in core, or core runs in the cloud mode. email-taken: another OpenCelium user has"
			+ " the email as its email, in any letter case, or as its username.")
	ResponseEntity<?> changeEmail(@AuthenticationPrincipal UserPrincipal principal,
			@Valid @RequestBody OwnEmailRequest request) {
		return switch (account.changeEmail(principal, request.currentPassword(), request.email())) {
			case OwnAccountResult.Changed _ -> ResponseEntity.noContent().build();
			case OwnAccountResult.Refused refused ->
				OwnAccountRefusals.response(EMAIL_PATH, refused.refusal(), refused.reason());
		};
	}

}
