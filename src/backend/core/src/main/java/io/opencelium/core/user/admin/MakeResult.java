package io.opencelium.core.user.admin;

import java.util.List;

/** The result of the make of an OpenCelium user by an admin. */
sealed interface MakeResult {

	/**
	 * Core made the OpenCelium user.
	 *
	 * @param user     the user data of the new OpenCelium user
	 * @param password the generated password of the new OpenCelium user, which only the response of the make shows. The
	 *                 caller zeroes it after the response.
	 */
	record Made(UserData user, GeneratedPassword password) implements MakeResult {

	}

	/**
	 * A field of the make breaks a rule. Core made no OpenCelium user.
	 *
	 * @param errors each field that breaks a rule, in the order username, email, roles
	 */
	record Invalid(List<FieldError> errors) implements MakeResult {

		public Invalid {
			errors = List.copyOf(errors);
		}

	}

	/** Another OpenCelium user has the username as its username or its email. Core made no OpenCelium user. */
	record UsernameTaken() implements MakeResult {

	}

	/** Another OpenCelium user has the email as its email or its username. Core made no OpenCelium user. */
	record EmailTaken() implements MakeResult {

	}

}
