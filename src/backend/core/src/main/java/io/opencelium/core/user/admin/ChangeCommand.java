package io.opencelium.core.user.admin;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import io.swagger.v3.oas.annotations.media.Schema;
import tools.jackson.databind.JsonNode;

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

	static final String EMAIL = MakeCommand.EMAIL;

	static final String ROLES = MakeCommand.ROLES;

	static final String LOCKED = "locked";

	ChangeCommand {
		roles = roles == null ? null : Collections.unmodifiableList(new ArrayList<>(roles));
		named = Set.copyOf(named);
	}

	/**
	 * Not with {@code readValue}: Jackson gives {@code null} for a missing field and for a JSON null, but only the JSON
	 * null removes the email. The result is {@code null} when a field has the wrong JSON type.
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

	boolean names(String field) {
		return named.contains(field);
	}

	private static List<String> rolesOf(JsonNode array) {
		List<String> roles = new ArrayList<>();
		for (JsonNode item : array) {
			roles.add(item.isString() ? item.stringValue() : null);
		}
		return roles;
	}

	@Override
	public String toString() {
		return "ChangeCommand[]";
	}

}
