package io.opencelium.core.user;

public interface OidcUserService {

	/** Only with the claims of an ID token that core checked: the call makes a user for an account that has none. */
	UserAccount findOrCreateByOidcLink(String providerId, OidcIdentity identity);

	/**
	 * Only for an OIDC provider with the email-link option: its IdP can then log in as a user that exists, also as an
	 * admin, with the email of that user.
	 */
	UserAccount findOrCreateByOidcLinkOrEmail(String providerId, OidcIdentity identity);

	UserAccount findOrCreateByOidcLink(String providerId, OidcIdentity identity, MappedRoles roles);

	UserAccount findOrCreateByOidcLinkOrEmail(String providerId, OidcIdentity identity, MappedRoles roles);

}
