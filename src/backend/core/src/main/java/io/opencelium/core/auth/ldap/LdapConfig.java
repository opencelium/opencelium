package io.opencelium.core.auth.ldap;

import java.util.List;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.core.config.OpenCeliumProperties;
import io.opencelium.core.settings.SettingDefinition;
import io.opencelium.core.settings.SettingType;

/**
 * The LDAP login strategy: the LDAP client and the installation setting of the LDAP configuration. The setting has no
 * LDAP configuration by default, and it has at most 1. A change of the setting binds at the LDAP server before the
 * save.
 */
@Configuration(proxyBeanMethods = false)
class LdapConfig {

	/** The number of LDAP configurations of an installation: 1 or none. */
	private static final int MAX_DIRECTORIES = 1;

	/** Each request to an LDAP server runs on a new virtual thread, which an interrupt at the timeout ends at once. */
	@Bean
	LdapClient ldapClient() {
		return new LdapClient(Thread.ofVirtual().name("ldap-request-", 0).factory());
	}

	@Bean
	SettingDefinition ldapDirectoriesSetting(OpenCeliumProperties properties, LdapClient client,
			SecretProvider secrets) {
		var rule = new LdapDirectoriesBindRule(new LdapDirectories(properties.deploymentMode()), client, secrets);
		return new SettingDefinition(LdapDirectories.KEY, SettingType.LIST, List.of(), 0, MAX_DIRECTORIES,
				LdapDirectories.ITEMS, rule);
	}

}
