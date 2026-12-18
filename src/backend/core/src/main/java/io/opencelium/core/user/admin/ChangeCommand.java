package io.opencelium.core.user.admin;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import io.swagger.v3.oas.annotations.media.Schema;
import tools.jackson.databind.JsonNode;

/**
 * The input of the change of an OpenCelium user, as the body of the request gives it. Nothing in it is examined yet: the
 * change examines each field and reports each one that breaks a rule. The body names only the fields that change. A
 * field that the body does not name keeps its value, and a field that the body names with the JSON value {@code null}
 * is a different case: it removes the email, and it breaks the rule of the roles and of the lock state. So the command
 * holds the names of the fields that the body has. The text of the value shows no field, because an email names a
 * person and Spring writes a body to the log.
 *
 * @param email  the new email, or {@code null} without a value
 * @param roles  the new roles, or {@code null} without a value; a role that is no text is {@code null} in the list
 * @param locked the new lock state, or {@code null} without a value
 * @param named  the names of the fields that the body has, also with the JSON value {@code null}
 */
@Schema(description = "The fields of an OpenCelium user to change. The body names only the fields that change: a field"
		+ " that it does not name keeps its value. The body has no other field that core reads. A body without a field"
		+ " that core reads changes nothing.")
record ChangeCommand(
		@Schema(description = "The new email of the OpenCelium user, which core keeps in lower case. Another OpenCelium"
				+ " user of the tenant must not have it as its email or its username. The value null removes the"
				+ " email.", types = { "string", "null" }) String email,
		@Schema(description = "The new roles of the OpenCelium user: ADMIN and MEMBER. They replace the stored roles. An"
				+ " empty list removes each role. The value null is an error.") List<String> roles,
		@Schema(description = "The new lock state: true locks the OpenCelium user and ends each of its sessions, false"
				+ " unlocks it. The value must be a JSON boolean. The value null is an error.") Boolean locked,
		@Schema(hidden = true) Set<String> named) {

	/** The name of the field with the email, the same as in the body of the make. */
	static final String EMAIL = MakeCommand.EMAIL;

	/** The name of the field with the roles, the same as in the body of the make. */
	static final String ROLES = MakeCommand.ROLES;

	static final String LOCKED = "locked";

	ChangeCommand {
		roles = roles == null ? null : Collections.unmodifiableList(new ArrayList<>(roles));
		named = Set.copyOf(named);
	}

	/**
	 * The command of a JSON object. A field that is not 1 of the 3 fields is not read.
	 *
	 * @param body the JSON object of the request
	 * @return the command; {@code null} when a field that the body has does not have the JSON type of its field: the
	 *         email is a text, the roles are an array, and the lock state is a boolean, each also with the value
	 *         {@code null}. A text or a number is no boolean, so core never reads {@code "true"} or {@code 1} as a lock.
	 */
	static ChangeCommand of(JsonNode body) {
		Set<String> named = new HashSet<>();
		String email = null;
		List<String> roles = null;
		Boolean locked = null;
		JsonNode node = body.get(EMAIL);
		if (node != null) {
			named.add(EMAIL);
			if (node.isString()) {
				email = node.stringValue();
			}
			else if (!node.isNull()) {
				return null;
			}
		}
		node = body.get(ROLES);
		if (node != null) {
			named.add(ROLES);
			if (node.isArray()) {
				roles = rolesOf(node);
			}
			else if (!node.isNull()) {
				return null;
			}
		}
		node = body.get(LOCKED);
		if (node != null) {
			named.add(LOCKED);
			if (node.isBoolean()) {
				locked = node.booleanValue();
			}
			else if (!node.isNull()) {
				return null;
			}
		}
		return new ChangeCommand(email, roles, locked, named);
	}

	/** Whether the body has the field, also with the JSON value {@code null}. */
	boolean names(String field) {
		return named.contains(field);
	}

	/** The items of the JSON array as texts; an item that is no text is {@code null}, which no role is. */
	private static List<String> rolesOf(JsonNode array) {
		List<String> roles = new ArrayList<>();
		for (JsonNode item : array) {
			roles.add(item.isString() ? item.stringValue() : null);
		}
		return roles;
	}

	/** Without any field. */
	@Override
	public String toString() {
		return "ChangeCommand[]";
	}

}
