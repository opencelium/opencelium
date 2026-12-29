package io.opencelium.core.auth.oidc;

import java.util.List;

import io.opencelium.core.user.OidcIdentity;

record CheckedIdToken(OidcIdentity identity, List<String> groups) {

	CheckedIdToken {
		groups = List.copyOf(groups);
	}

	/** Without the identity and the groups: they name a person. */
	@Override
	public String toString() {
		return "CheckedIdToken[groups=" + groups.size() + "]";
	}

}
