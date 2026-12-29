package io.opencelium.core.user.admin;

import java.util.List;

sealed interface MakeResult {

	record Made(UserData user, GeneratedPassword password) implements MakeResult {

	}

	record Invalid(List<FieldError> errors) implements MakeResult {

		public Invalid {
			errors = List.copyOf(errors);
		}

	}

	record UsernameTaken() implements MakeResult {

	}

	record EmailTaken() implements MakeResult {

	}

}
