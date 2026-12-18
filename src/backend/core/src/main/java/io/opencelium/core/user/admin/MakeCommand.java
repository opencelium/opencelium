package io.opencelium.core.user.admin;

import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * The input of the make of an OpenCelium user, as the body of the request gives it. Nothing in it is examined yet: the
 * make examines each field and reports each one that breaks a rule. A JSON {@code null} and a missing field are the
 * same here. The text of the value shows no field, because a username can be an email and Spring writes a body to the
 * log.
 *
 * @param username the username; no default
 * @param email    the email of the new OpenCelium user; {@code null} for a user without an email
 * @param roles    the roles of the new OpenCelium user; {@code null} for the default role, and an empty list for a user
 *                 without a role
 */
@Schema(description = "The new OpenCelium user. The body has no other field that core reads.")
record MakeCommand(
		@Schema(description = "The username: 1 to " + Username.MAX_CHARACTERS + " characters, without whitespace and"
				+ " without a control character. Another OpenCelium user of the tenant must not have it as its"
				+ " username or its email.", requiredMode = Schema.RequiredMode.REQUIRED) String username,
		@Schema(description = "The email of the OpenCelium user, which core keeps in lower case. Another OpenCelium"
				+ " user of the tenant must not have it as its email or its username. Without it, or with null, the"
				+ " OpenCelium user has no email.", types = { "string", "null" }) String email,
		@Schema(description = "The roles of the OpenCelium user: ADMIN and MEMBER. Without it, or with null, the"
				+ " role is MEMBER. An empty list gives no role.", types = { "array", "null" }) List<String> roles) {

	static final String USERNAME = "username";

	static final String EMAIL = "email";

	static final String ROLES = "roles";

	/** Without any field. */
	@Override
	public String toString() {
		return "MakeCommand[]";
	}

}
