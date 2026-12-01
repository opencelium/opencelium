package io.opencelium.core.auth.ldap;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import io.opencelium.core.settings.SettingDefinition;
import io.opencelium.core.settings.SettingRule;
import io.opencelium.core.testsupport.CloudStart;
import io.opencelium.core.testsupport.MongoIntegrationTest;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * In the cloud mode the installation has no LDAP login strategy: the setting of the LDAP configuration of the running
 * application refuses each LDAP configuration, also a valid one of the self-host mode, with the problem
 * {@code invalid-value}. Thus a change refuses it even when a later rule lets a user change an installation setting
 * in the cloud mode. That no OpenCelium user changes an installation setting in the cloud mode today is the subject of
 * the settings cloud test.
 */
@MongoIntegrationTest
class LdapCloudTest {

	private static final String KEY = "ldap.directories";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		CloudStart.register(registry, LdapCloudTest.class, () -> dataDir);
	}

	@Autowired
	List<SettingDefinition> definitions;

	@Test
	void validateRefusesTheLdapConfigurationWhenTheModeIsCloud() {
		assertThat(theRuleOfTheLdapConfiguration().validate(List.of(validDirectory()))).isFalse();
	}

	@Test
	void problemOfGivesInvalidValueWhenTheModeIsCloud() {
		assertThat(theRuleOfTheLdapConfiguration().problemOf(List.of(validDirectory()), null))
			.contains("invalid-value");
	}

	/** The rule of the setting of the LDAP configuration; the assertion fails when the application has no such rule. */
	private SettingRule theRuleOfTheLdapConfiguration() {
		assertThat(definitions).extracting(SettingDefinition::key).as("the setting keys of the application")
			.contains(KEY);
		SettingDefinition ldap = definitions.stream()
			.filter(definition -> definition.key().equals(KEY))
			.findFirst()
			.orElseThrow();
		assertThat(ldap.rule()).as("the rule of the LDAP configuration").isNotNull();
		return ldap.rule();
	}

	/** An LDAP configuration that the self-host mode accepts, with a new random bind password. */
	private static Map<String, Object> validDirectory() {
		Map<String, Object> directory = new LinkedHashMap<>();
		directory.put("id", "corp");
		directory.put("server-urls", List.of("ldaps://dir1.example.com:636"));
		directory.put("bind-dn", "cn=reader,dc=example,dc=com");
		directory.put("bind-password", UUID.randomUUID().toString());
		directory.put("user-search-base", "ou=people,dc=example,dc=com");
		directory.put("user-search-filter", "(uid={0})");
		directory.put("username-attribute", "uid");
		directory.put("email-attribute", "mail");
		directory.put("plain-ldap", false);
		directory.put("timeout-seconds", 5);
		return directory;
	}

}
