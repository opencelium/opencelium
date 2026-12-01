package io.opencelium.core.auth;

import io.opencelium.core.config.DeploymentMode;
import io.opencelium.core.settings.SettingRule;

/**
 * The LDAP configuration of the installation: the rule of the LDAP login strategy for a valid value.
 * <p>
 * The rule refuses a list in which the item breaks 1 of these rules:
 * <ul>
 * <li>Each server URL uses {@code ldap} or {@code ldaps}.</li>
 * <li>A server URL with {@code ldap} needs the plain-LDAP option, which is off when the item does not give it: with
 * {@code ldap}, a person on the network can read the bind password and each LDAP password.</li>
 * <li>The server URLs do not mix {@code ldap} and {@code ldaps}.</li>
 * <li>The deployment mode is the self-host mode: the cloud mode has no LDAP login strategy, so it refuses each LDAP
 * configuration.</li>
 * </ul>
 */
final class LdapDirectories implements SettingRule {

	/**
	 * The warning in the application log while the LDAP configuration has a server URL with {@code ldap}, at each
	 * save and at each start.
	 */
	static final String PLAIN_LDAP_WARNING = "The LDAP configuration has a server URL with ldap: the bind password"
			+ " and each LDAP password go over the network without encryption.";

	private final DeploymentMode mode;

	LdapDirectories(DeploymentMode mode) {
		this.mode = mode;
	}

	/**
	 * @param value the items of a change, whose form the list of the setting accepts
	 * @return {@code true} when the item passes the rules of the LDAP login strategy in the deployment mode
	 */
	@Override
	public boolean validate(Object value) {
		throw new UnsupportedOperationException("The rule of the LDAP configuration is not implemented yet.");
	}

}
