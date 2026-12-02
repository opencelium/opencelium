package io.opencelium.core.auth.ldap;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.common.secret.SecretReference;
import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.config.DeploymentMode;
import io.opencelium.core.testsupport.fake.FakeLdapDirectory;
import io.opencelium.core.testsupport.fake.FakeLdapDirectory.Bind;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

/**
 * The bind rule of the LDAP configuration examines a change with a bind at the LDAP server, after the form rules. A
 * kept bind password comes from the secret provider, and the rule zeroes its bytes after the bind, also after a
 * refused bind. An accepted bind of a configuration with a server URL with {@code ldap} writes the plain-LDAP warning
 * once; a configuration with only {@code ldaps} server URLs writes none. A change that the form rules refuse sends no
 * bind.
 * <p>
 * The items of a change have the form that the settings service gives a rule: each field with its default. The stored
 * items have the form of a read of a feature: each field with its default, and the secret reference itself in the
 * field of the bind password, so that the rule parses no form of the settings document. The binds go to the
 * in-memory LDAP directory of the tests; a bind at an {@code ldaps} server URL is accepted only by a stub of the LDAP
 * client, because no LDAP server of a test has a certificate that the JVM trusts.
 */
@ExtendWith(OutputCaptureExtension.class)
class LdapDirectoriesBindRuleTest {

	private static final String BIND_DN = "cn=reader," + FakeLdapDirectory.BASE_DN;

	private static final String LDAPS_URL = "ldaps://dir1.example.com:636";

	private static final String SECOND_LDAPS_URL = "ldaps://dir2.example.com:636";

	private final String bindPassword = UUID.randomUUID().toString();

	private final FakeLdapDirectory directory = new FakeLdapDirectory(BIND_DN, bindPassword);

	private final LdapDirectories forms = new LdapDirectories(DeploymentMode.SELF_HOST);

	private final LdapClient client = new LdapClient(Thread.ofVirtual().name("ldap-guard-", 0).factory());

	private final SecretProvider secrets = mock(SecretProvider.class);

	@AfterEach
	void stopTheLdapDirectory() {
		directory.close();
	}

	@Test
	void problemOfZeroesTheKeptBindPasswordWhenTheLdapServerAcceptsTheBind() {
		SecretReference reference = new SecretReference(TenantId.SYSTEM, UUID.randomUUID().toString());
		byte[] keptPassword = bindPassword.getBytes(StandardCharsets.UTF_8);
		given(secrets.read(reference)).willReturn(keptPassword);
		var rule = new LdapDirectoriesBindRule(forms, client, secrets);

		Optional<String> problem = rule.problemOf(List.of(change(List.of(directory.url()), true, null)),
				List.of(stored(List.of(directory.url()), reference)));

		assertThat(problem).isEmpty();
		assertThat(directory.binds()).containsExactly(Bind.of(BIND_DN, true));
		assertThat(keptPassword).as("the bytes of the kept bind password").containsOnly(0);
	}

	@Test
	void problemOfZeroesTheKeptBindPasswordWhenTheLdapServerRefusesTheBind() {
		SecretReference reference = new SecretReference(TenantId.SYSTEM, UUID.randomUUID().toString());
		byte[] keptPassword = UUID.randomUUID().toString().getBytes(StandardCharsets.UTF_8);
		given(secrets.read(reference)).willReturn(keptPassword);
		var rule = new LdapDirectoriesBindRule(forms, client, secrets);

		Optional<String> problem = rule.problemOf(List.of(change(List.of(directory.url()), true, null)),
				List.of(stored(List.of(directory.url()), reference)));

		assertThat(problem).contains("ldap-bind-refused");
		assertThat(directory.binds()).containsExactly(Bind.of(BIND_DN, false));
		assertThat(keptPassword).as("the bytes of the kept bind password").containsOnly(0);
	}

	@Test
	void problemOfWritesNoWarningWhenTheLdapServerAcceptsTheBindAndEachServerUrlHasLdaps(CapturedOutput output) {
		LdapClient acceptingClient = mock(LdapClient.class);
		given(acceptingClient.bind(any(), any(), any(), any())).willReturn(new BindResult.Bound());
		var rule = new LdapDirectoriesBindRule(forms, acceptingClient, secrets);

		Optional<String> problem = rule
			.problemOf(List.of(change(List.of(LDAPS_URL, SECOND_LDAPS_URL), false, bindPassword)), null);

		assertThat(problem).isEmpty();
		assertThat(warningLines(output)).isEmpty();
	}

	@Test
	void problemOfWritesTheWarningOnceWhenTheLdapServerAcceptsTheBindAndAServerUrlHasLdap(CapturedOutput output) {
		var rule = new LdapDirectoriesBindRule(forms, client, secrets);

		Optional<String> problem = rule.problemOf(List.of(change(List.of(directory.url()), true, bindPassword)), null);

		assertThat(problem).isEmpty();
		assertThat(directory.binds()).containsExactly(Bind.of(BIND_DN, true));
		assertThat(warningLines(output)).hasSize(1);
	}

	@Test
	void problemOfGivesInvalidValueAndSendsNoBindWhenTheFormRulesRefuseTheChange(CapturedOutput output) {
		var rule = new LdapDirectoriesBindRule(forms, client, secrets);

		Optional<String> problem = rule.problemOf(List.of(change(List.of(directory.url()), false, bindPassword)),
				null);

		assertThat(problem).contains("invalid-value");
		assertThat(directory.binds()).as("the binds of a change with ldap and without the plain-LDAP option").isEmpty();
		assertThat(warningLines(output)).isEmpty();
	}

	/**
	 * An LDAP configuration of a change as the settings service gives it to a rule, with each field and the default
	 * timeout; without a bind password when it is null, so that it keeps the stored one.
	 */
	private static Map<String, Object> change(List<String> serverUrls, boolean plainLdap, String bindPassword) {
		Map<String, Object> directory = new LinkedHashMap<>();
		directory.put("id", "corp");
		directory.put("server-urls", serverUrls);
		directory.put("bind-dn", BIND_DN);
		if (bindPassword != null) {
			directory.put("bind-password", bindPassword);
		}
		directory.put("user-search-base", "ou=people," + FakeLdapDirectory.BASE_DN);
		directory.put("user-search-filter", "(uid={0})");
		directory.put("username-attribute", "uid");
		directory.put("email-attribute", "mail");
		directory.put("plain-ldap", plainLdap);
		directory.put("timeout-seconds", LdapDirectories.DEFAULT_TIMEOUT_SECONDS);
		return directory;
	}

	/**
	 * The stored LDAP configuration as the settings service gives it to a rule, in the form of a read of a feature:
	 * plain LDAP, the default timeout, and the secret reference of the bind password.
	 */
	private static Map<String, Object> stored(List<String> serverUrls, SecretReference bindPassword) {
		Map<String, Object> directory = new LinkedHashMap<>();
		directory.put("id", "corp");
		directory.put("server-urls", serverUrls);
		directory.put("bind-dn", BIND_DN);
		directory.put("bind-password", bindPassword);
		directory.put("user-search-base", "ou=people," + FakeLdapDirectory.BASE_DN);
		directory.put("user-search-filter", "(uid={0})");
		directory.put("username-attribute", "uid");
		directory.put("email-attribute", "mail");
		directory.put("plain-ldap", true);
		directory.put("timeout-seconds", LdapDirectories.DEFAULT_TIMEOUT_SECONDS);
		return directory;
	}

	/** The lines of the output that hold the warning of a server URL with {@code ldap}. */
	private static List<String> warningLines(CapturedOutput output) {
		return output.getAll().lines().filter(line -> line.contains(LdapDirectories.PLAIN_LDAP_WARNING)).toList();
	}

}
