package io.opencelium.core.auth.ldap;

import java.util.List;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.core.auth.shared.LoginPlaces;
import io.opencelium.core.config.OpenCeliumProperties;
import io.opencelium.core.settings.SettingDefinition;
import io.opencelium.core.settings.SettingReader;
import io.opencelium.core.settings.SettingType;
import io.opencelium.core.user.LdapUserService;
import io.opencelium.core.user.RoleMappingLinks;

@Configuration(proxyBeanMethods = false)
class LdapConfig {

	static final String LOGIN_PLACES = "ldapLoginPlaces";

	/** A login with an unknown name searches each of them inside 1 total wait. */
	private static final int MAX_DIRECTORIES = 5;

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

	@Bean
	RoleMappingLinks ldapRoleMappingLinks(SettingReader settings) {
		return new LdapRoleMappingLinks(settings);
	}

	/** Not the places of the OIDC logins, so that a slow IdP does not stop the LDAP logins. */
	@Bean(name = LOGIN_PLACES, defaultCandidate = false)
	LoginPlaces ldapLoginPlaces() {
		return new LoginPlaces();
	}

	@Bean
	LdapLoginStrategy ldapLoginStrategy(SettingReader settings, SecretProvider secrets, LdapClient client,
			LdapUserService users, @Qualifier(LOGIN_PLACES) LoginPlaces places) {
		return new LdapLoginStrategy(settings, secrets, client, users, places);
	}

}
