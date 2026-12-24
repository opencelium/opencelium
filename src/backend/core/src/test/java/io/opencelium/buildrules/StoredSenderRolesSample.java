package io.opencelium.buildrules;

import io.opencelium.core.authz.StoredSender;

/** Breaks the rule "only core.authz examines a role of the sender": a feature reads the stored roles of the sender. */
class StoredSenderRolesSample {

	boolean isAdmin(StoredSender sender) {
		return sender.roles().contains("ADMIN");
	}

}
