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

/**
 * The LDAP login strategy: the LDAP client, the login strategy itself and the installation setting of the LDAP
 * configurations. The setting has no LDAP configuration by default, and it has at most 5, 1 for each LDAP directory. A
 * change of the setting binds at the LDAP server of each LDAP configuration before the save.
 */
@Configuration(proxyBeanMethods = false)
class LdapConfig {

	/** The name of the bean of the places of the LDAP logins; a test replaces the bean by this name. */
	static final String LOGIN_PLACES = "ldapLoginPlaces";

	/**
	 * The most LDAP configurations of an installation. A login with an unknown name can search each of them inside 1
	 * total wait, so the limit keeps the search time of 1 login small.
	 */
	private static final int MAX_DIRECTORIES = 5;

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

	/** Tells the user feature which LDAP links have role mapping, so that an admin cannot change their roles. */
	@Bean
	RoleMappingLinks ldapRoleMappingLinks(SettingReader settings) {
		return new LdapRoleMappingLinks(settings);
	}

	/** The LDAP logins have places of their own, so that they and the OIDC logins do not wait for each other. */
	@Bean(name = LOGIN_PLACES, defaultCandidate = false)
	LoginPlaces ldapLoginPlaces() {
		return new LoginPlaces();
	}

	/**
	 * The LDAP login strategy, a plain bean and no authentication provider, so that Spring Security builds no global
	 * authentication manager from it. The bean exists in each deployment mode. Only the selection of the self-host mode
	 * gets its authentication provider, and only that selection gives it a login.
	 */
	@Bean
	LdapLoginStrategy ldapLoginStrategy(SettingReader settings, SecretProvider secrets, LdapClient client,
			LdapUserService users, @Qualifier(LOGIN_PLACES) LoginPlaces places) {
		return new LdapLoginStrategy(settings, secrets, client, users, places);
	}

}
