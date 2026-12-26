package io.opencelium.core.auth.ldap;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.mongodb.client.model.ReplaceOptions;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.common.secret.SecretReference;
import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.auth.shared.LoginPlaces;
import io.opencelium.core.auth.shared.NoLoginPlaces;
import io.opencelium.core.settings.SettingDefinition;
import io.opencelium.core.settings.SettingRule;
import io.opencelium.core.testsupport.CloudStart;
import io.opencelium.core.testsupport.LdapRequests;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.fake.FakeLdapDirectory;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * In the cloud mode the installation has no LDAP login strategy: the setting of the LDAP configuration of the running
 * application refuses each LDAP configuration, also a valid one of the self-host mode, with the problem
 * {@code invalid-value}. Thus a change refuses it even when a later rule lets a user change an installation setting
 * in the cloud mode. That no OpenCelium user changes an installation setting in the cloud mode today is the subject of
 * the settings cloud test.
 * <p>
 * The login endpoint has no LDAP login strategy in the cloud mode either: a login with the username and the LDAP
 * password of an LDAP account starts no session and sends no request to the LDAP directory, also when the database
 * holds an LDAP configuration. No change can save one in the cloud mode, so the case writes it into the settings
 * document, with its bind password as a secret of the installation, as a save of the self-host mode keeps it. The limit
 * of the LDAP logins does not apply either: the login gets the same response when no LDAP login gets a place.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class LdapCloudTest {

	private static final String KEY = "ldap.directories";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		CloudStart.register(registry, LdapCloudTest.class, () -> dataDir);
	}

	/** No LDAP login gets a place, so a login that asks for one gets another response. */
	@TestBean(name = LdapConfig.LOGIN_PLACES, methodName = "noPlaces")
	LoginPlaces ldapLoginPlaces;

	@Autowired
	List<SettingDefinition> definitions;

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	SecretProvider secrets;

	static LoginPlaces noPlaces() {
		return NoLoginPlaces.create();
	}

	@Test
	void validateRefusesTheLdapConfigurationWhenTheModeIsCloud() {
		assertThat(theRuleOfTheLdapConfiguration().validate(List.of(validDirectory()))).isFalse();
	}

	@Test
	void problemOfGivesInvalidValueWhenTheModeIsCloud() {
		assertThat(theRuleOfTheLdapConfiguration().problemOf(List.of(validDirectory()), null))
			.contains("invalid-value");
	}

	@Test
	void loginGivesInvalidCredentialsAndSendsNoRequestToTheLdapDirectoryWhenTheModeIsCloud() {
		String bindPassword = UUID.randomUUID().toString();
		String ldapPassword = UUID.randomUUID().toString();
		try (FakeLdapDirectory directory = new FakeLdapDirectory(LdapRequests.BIND_DN, bindPassword)) {
			directory.addAccount("jdoe", "jdoe@example.com", ldapPassword);
			storeTheLdapConfiguration(directory, bindPassword);

			MvcTestResult login = LoginRequests.logIn(mvc, "jdoe", ldapPassword);

			LoginRequests.assertProblem(login, HttpStatus.UNAUTHORIZED, "invalid-credentials");
			assertThat(directory.requestCount()).as("the requests at the LDAP directory").isZero();
		}
	}

	/**
	 * Writes the LDAP configuration of the fake LDAP directory into the settings document, in the form of a save of the
	 * self-host mode: the bind password is a secret of the installation, and the item holds its secret reference.
	 */
	private void storeTheLdapConfiguration(FakeLdapDirectory directory, String bindPassword) {
		SecretReference reference = secrets.store(TenantId.SYSTEM, bindPassword.getBytes(StandardCharsets.UTF_8));
		Document stored = new Document("id", "corp").append("server-urls", List.of(directory.url()))
			.append("bind-dn", LdapRequests.BIND_DN)
			.append("bind-password", new Document("owner", reference.owner().value()).append("id", reference.id()))
			.append("user-search-base", FakeLdapDirectory.PEOPLE_DN)
			.append("user-search-filter", LdapRequests.UID_FILTER)
			.append("username-attribute", "uid")
			.append("email-attribute", "mail")
			.append("plain-ldap", true)
			.append("timeout-seconds", 1);
		mongo.getCollection("settings").replaceOne(new Document("_id", "installation"),
				new Document("_id", "installation").append("ldap", new Document("directories", List.of(stored))),
				new ReplaceOptions().upsert(true));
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
