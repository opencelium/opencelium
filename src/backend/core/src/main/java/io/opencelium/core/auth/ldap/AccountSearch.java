package io.opencelium.core.auth.ldap;

import java.util.Optional;

import javax.naming.InvalidNameException;
import javax.naming.ldap.LdapName;

/**
 * The search for the LDAP account of a username, from the LDAP configuration.
 *
 * @param base              the user search base: the search finds an LDAP account below it
 * @param filter            the user search filter, with {@code {0}} for the username
 * @param usernameAttribute the attribute of an LDAP account that holds its username
 * @param emailAttribute    the attribute of an LDAP account that holds its email
 */
record AccountSearch(String base, String filter, String usernameAttribute, String emailAttribute) {

	/** The part of the user search filter that the encoded username of a login replaces. */
	static final String USERNAME_PLACEHOLDER = "{0}";

	/**
	 * The text as a DN. The JDK refuses a bad escape or a bad hex value with {@link IllegalArgumentException} and each
	 * other text that is not a DN with {@link InvalidNameException}. The result keeps no part of either error, because
	 * its message holds the text.
	 *
	 * @return the DN, or empty when the text is not a DN
	 */
	static Optional<LdapName> dnOf(String text) {
		try {
			return Optional.of(new LdapName(text));
		}
		catch (InvalidNameException | IllegalArgumentException ex) {
			return Optional.empty();
		}
	}

}
