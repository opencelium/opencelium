package io.opencelium.core.user.admin;

sealed interface PasswordResetResult {

	record Reset(GeneratedPassword password) implements PasswordResetResult {

	}

	record NotFound() implements PasswordResetResult {

	}

	record NotLocalUser() implements PasswordResetResult {

	}

}
