package io.opencelium.core.user.admin;

/**
 * A username breaks a username rule. The exception names the rule as a problem, so that the error response gives its
 * problem code. The message does not repeat the username: a username can be an email.
 */
final class InvalidUsernameException extends IllegalArgumentException {

	private final UsernameProblem problem;

	InvalidUsernameException(UsernameProblem problem) {
		super("The username breaks a username rule.");
		this.problem = problem;
	}

	UsernameProblem problem() {
		return problem;
	}

}
