package io.opencelium.core.auth.ldap;

import java.util.Optional;

import javax.naming.InvalidNameException;
import javax.naming.ldap.LdapName;

record AccountSearch(String base, String filter, String usernameAttribute, String emailAttribute) {

	static final String USERNAME_PLACEHOLDER = "{0}";

	/**
	 * The LDAP provider reads a search base that is a text as a composite name, in which a {@code /} separates 2 names,
	 * so a search needs this DN.
	 */
	static Optional<LdapName> dnOf(String text) {
		try {
			return Optional.of(new LdapName(text));
		}
		catch (InvalidNameException | IllegalArgumentException ex) {
			// The JDK gives an IllegalArgumentException for a bad escape or a bad hexadecimal value.
			return Optional.empty();
		}
	}

}
