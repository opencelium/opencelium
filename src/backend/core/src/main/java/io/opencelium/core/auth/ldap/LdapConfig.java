package io.opencelium.core.auth.ldap;

import java.util.List;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import io.opencelium.core.config.OpenCeliumProperties;
import io.opencelium.core.settings.SettingDefinition;
import io.opencelium.core.settings.SettingType;

/**
 * The LDAP login strategy: the installation setting of the LDAP configuration. The setting has no LDAP configuration
 * by default, and it has at most 1.
 */
@Configuration(proxyBeanMethods = false)
class LdapConfig {

	/** The number of LDAP configurations of an installation: 1 or none. */
	private static final int MAX_DIRECTORIES = 1;

	@Bean
	SettingDefinition ldapDirectoriesSetting(OpenCeliumProperties properties) {
		return new SettingDefinition(LdapDirectories.KEY, SettingType.LIST, List.of(), 0, MAX_DIRECTORIES,
				LdapDirectories.ITEMS, new LdapDirectories(properties.deploymentMode()));
	}

}
