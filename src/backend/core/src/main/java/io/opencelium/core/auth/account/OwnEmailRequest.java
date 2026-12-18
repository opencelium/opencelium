package io.opencelium.core.auth.account;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import io.opencelium.core.auth.AuthError;

/**
 * The body of the change of the own email. The current password stays in the array that Jackson reads, without a copy
 * as a text, and the service zeroes it after use. The email has no length limit of its own: the limit of the body
 * holds.
 *
 * @param currentPassword the current password of the OpenCelium user
 * @param email           the new email
 */
@Schema(description = "The current password of the current OpenCelium user and its new email.")
record OwnEmailRequest(
		@Schema(description = "The current password of the OpenCelium user: at most " + AuthError.MAX_LENGTH
				+ " characters.", type = "string", format = "password", maxLength = AuthError.MAX_LENGTH)
		@NotNull @Size(max = AuthError.MAX_LENGTH) char[] currentPassword,
		@Schema(description = "The new email: 1 '@' with a character before it and after it, and no whitespace and no"
				+ " control character. Core keeps it in lower case. It has no length limit of its own: the body has at"
				+ " most " + AuthError.MAX_BODY_BYTES + " bytes.")
		@NotNull String email) {

	/** Without the password and the email: Spring writes the body of a request to the log at the level DEBUG. */
	@Override
	public String toString() {
		return "OwnEmailRequest[currentPassword=****, email=****]";
	}

}
