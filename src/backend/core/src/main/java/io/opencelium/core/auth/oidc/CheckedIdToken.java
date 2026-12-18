package io.opencelium.core.auth.oidc;

import java.util.List;

import io.opencelium.core.user.OidcIdentity;

/**
 * The values of a checked ID token that the OIDC login uses: the person, and the groups of the person from the group
 * claim of the OIDC provider. The groups never leave the login strategy. The value shows neither the person nor a
 * group, only the number of the groups.
 *
 * @param identity the person of the ID token
 * @param groups   the groups of the person; empty when the OIDC provider has no group claim, the ID token has no such
 *                 claim, or the claim is not a text or a list of texts
 */
record CheckedIdToken(OidcIdentity identity, List<String> groups) {

	CheckedIdToken {
		groups = List.copyOf(groups);
	}

	/** Without the identity and the groups: the email, the subject and a group name a person. */
	@Override
	public String toString() {
		return "CheckedIdToken[groups=" + groups.size() + "]";
	}

}
