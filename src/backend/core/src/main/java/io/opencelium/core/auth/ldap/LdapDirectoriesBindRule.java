package io.opencelium.core.auth.ldap;

import java.util.Optional;

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.core.settings.SettingRule;

/**
 * The rule of the LDAP configuration for a change: the form rules of {@link LdapDirectories}, then a bind with the
 * bind DN and the bind password of the change at the server URLs of the change, in their order and with the timeout
 * of the change. A refused change is not a save, so nothing of it reaches the stored LDAP configuration.
 * <p>
 * An item without a bind password keeps the stored one: the rule reads its plaintext through the secret provider at
 * the moment of the bind, and zeroes the bytes after the bind, also when the bind fails. A server that answers and
 * refuses the bind gives the problem {@code ldap-bind-refused}, and no server URL that answers within the timeout gives
 * {@code no-ldap-server}. The problems are fixed codes: no response and no log line shows the bind password, the bind
 * DN or an answer of an LDAP server. An accepted bind of a configuration with a server URL with {@code ldap} writes
 * {@link LdapDirectories#PLAIN_LDAP_WARNING} to the application log, once for each save.
 */
final class LdapDirectoriesBindRule implements SettingRule {

	private final LdapDirectories forms;

	private final LdapClient client;

	private final SecretProvider secrets;

	/**
	 * @param forms   the rules of the form of the LDAP configuration, which also refuse each LDAP configuration in the
	 *                cloud mode, before a bind
	 * @param client  binds at the server URLs
	 * @param secrets reads the plaintext of a kept bind password
	 */
	LdapDirectoriesBindRule(LdapDirectories forms, LdapClient client, SecretProvider secrets) {
		this.forms = forms;
		this.client = client;
		this.secrets = secrets;
	}

	@Override
	public boolean validate(Object value) {
		throw new UnsupportedOperationException("The bind rule of the LDAP configuration is not implemented yet.");
	}

	/**
	 * @param value  the items of a change with the default of each field that an item does not give
	 * @param stored the LDAP configurations as the database keeps them, with the secret reference of the bind
	 *               password, or {@code null}
	 */
	@Override
	public Optional<String> problemOf(Object value, Object stored) {
		throw new UnsupportedOperationException("The bind rule of the LDAP configuration is not implemented yet.");
	}

}
