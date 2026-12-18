package io.opencelium.core.auth.account;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import io.opencelium.core.auth.AuthError;

/**
 * The body of the change of the own password. The 2 passwords stay in the arrays that Jackson reads, without a copy as a
 * text, and the service zeroes them after use.
 *
 * @param currentPassword the current password of the OpenCelium user
 * @param newPassword     the new password
 */
@Schema(description = "The current password and the new password of the current OpenCelium user.")
record OwnPasswordRequest(
		@Schema(description = "The current password of the OpenCelium user: at most " + AuthError.MAX_LENGTH
				+ " characters.", type = "string", format = "password", maxLength = AuthError.MAX_LENGTH)
		@NotNull @Size(max = AuthError.MAX_LENGTH) char[] currentPassword,
		@Schema(description = "The new password: 12 characters or more, where a character is a Unicode code point, and"
				+ " at most 72 bytes in UTF-8. At most " + AuthError.MAX_LENGTH + " characters are read.",
				type = "string", format = "password", maxLength = AuthError.MAX_LENGTH)
		@NotNull @Size(max = AuthError.MAX_LENGTH) char[] newPassword) {

	/** Without the passwords: Spring writes the body of a request to the log at the level DEBUG. */
	@Override
	public String toString() {
		return "OwnPasswordRequest[currentPassword=****, newPassword=****]";
	}

}
