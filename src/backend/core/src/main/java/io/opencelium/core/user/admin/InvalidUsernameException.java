package io.opencelium.core.user.admin;

final class InvalidUsernameException extends IllegalArgumentException {

	private final UsernameProblem problem;

	/** Without the username: it can be an email. */
	InvalidUsernameException(UsernameProblem problem) {
		super("The username breaks a username rule.");
		this.problem = problem;
	}

	UsernameProblem problem() {
		return problem;
	}

}
