package io.opencelium.core.user.admin;

import java.util.List;

sealed interface ChangeResult {

	record Changed(UserData user) implements ChangeResult {

	}

	record Invalid(List<FieldError> errors) implements ChangeResult {

		public Invalid {
			errors = List.copyOf(errors);
		}

	}

	record NotFound() implements ChangeResult {

	}

	record EmailTaken() implements ChangeResult {

	}

	record RolesSetByLogin() implements ChangeResult {

	}

	record LastAdmin() implements ChangeResult {

	}

}
