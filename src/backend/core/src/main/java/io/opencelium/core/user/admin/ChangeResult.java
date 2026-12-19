package io.opencelium.core.user.admin;

import java.util.List;

/** The result of the change of an OpenCelium user by an admin. */
sealed interface ChangeResult {

	/**
	 * Core kept the change.
	 *
	 * @param user the user data of the OpenCelium user with the new values
	 */
	record Changed(UserData user) implements ChangeResult {

	}

	/**
	 * A field of the change breaks a rule. Core changed nothing.
	 *
	 * @param errors each field that breaks a rule, in the order email, roles, locked
	 */
	record Invalid(List<FieldError> errors) implements ChangeResult {

		public Invalid {
			errors = List.copyOf(errors);
		}

	}

	/** The current tenant has no OpenCelium user with the user ID. Core changed nothing. */
	record NotFound() implements ChangeResult {

	}

	/** Another OpenCelium user has the email as its email or its username. Core changed nothing. */
	record EmailTaken() implements ChangeResult {

	}

	/**
	 * The change names roles that differ from the stored roles of an OpenCelium user whose roles its login sets from
	 * role mapping. Core changed nothing.
	 */
	record RolesSetByLogin() implements ChangeResult {

	}

	/**
	 * The change would leave the tenant without an unlocked admin. Core undid the change as far as it can: the lock state
	 * and the roles come back.
	 */
	record LastAdmin() implements ChangeResult {

	}

}
