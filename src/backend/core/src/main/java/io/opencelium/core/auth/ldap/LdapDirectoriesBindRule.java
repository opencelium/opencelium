package io.opencelium.core.auth.ldap;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.common.secret.SecretReference;
import io.opencelium.core.settings.SettingRule;

final class LdapDirectoriesBindRule implements SettingRule {

	static final String BIND_REFUSED = "ldap-bind-refused";

	static final String NO_SERVER = "no-ldap-server";

	private static final Log log = LogFactory.getLog(LdapDirectoriesBindRule.class);

	private final LdapDirectories forms;

	private final LdapClient client;

	private final SecretProvider secrets;

	LdapDirectoriesBindRule(LdapDirectories forms, LdapClient client, SecretProvider secrets) {
		this.forms = forms;
		this.client = client;
		this.secrets = secrets;
	}

	@Override
	public boolean validate(Object value) {
		return forms.validate(value);
	}

	@Override
	public Optional<String> problemOf(Object value, Object stored) {
		Optional<String> invalid = SettingRule.super.problemOf(value, stored);
		if (invalid.isPresent()) {
			return invalid;
		}
		for (Object directory : (List<?>) value) {
			Optional<String> problem = bindProblemOf((Map<?, ?>) directory, stored);
			if (problem.isPresent()) {
				return problem;
			}
		}
		if (LdapDirectories.hasPlainServerUrl(value)) {
			log.warn(LdapDirectories.PLAIN_LDAP_WARNING);
		}
		return Optional.empty();
	}

	private Optional<String> bindProblemOf(Map<?, ?> directory, Object stored) {
		List<String> serverUrls = ((List<?>) directory.get(LdapDirectories.SERVER_URLS)).stream()
			.map(String.class::cast)
			.toList();
		Duration timeout = Duration.ofSeconds(((Number) directory.get(LdapDirectories.TIMEOUT_SECONDS)).longValue());
		String bindDn = (String) directory.get(LdapDirectories.BIND_DN);
		byte[] password = passwordOf(directory, stored);
		try {
			return switch (client.bind(serverUrls, timeout, bindDn, password)) {
				case BindResult.Bound bound -> Optional.empty();
				case BindResult.Refused refused -> {
					log.info("The change of the LDAP configuration is refused: an LDAP server refused the bind.");
					yield Optional.of(BIND_REFUSED);
				}
				case BindResult.NoServer noServer -> {
					log.info("The change of the LDAP configuration is refused: no server URL gave an LDAP answer"
							+ " within the timeout.");
					yield Optional.of(NO_SERVER);
				}
			};
		}
		finally {
			Arrays.fill(password, (byte) 0);
		}
	}

	private byte[] passwordOf(Map<?, ?> directory, Object stored) {
		if (directory.get(LdapDirectories.BIND_PASSWORD) instanceof String password) {
			return password.getBytes(StandardCharsets.UTF_8);
		}
		// The settings service refuses a new server URL without a new bind password before it calls this rule, so the
		// stored bind password goes to no new server.
		return storedPasswordOf(directory.get(LdapDirectories.ID), stored).map(secrets::read)
			.orElseThrow(() -> new IllegalStateException(
					"The LDAP configuration of the change has no bind password and keeps none."));
	}

	private static Optional<SecretReference> storedPasswordOf(Object id, Object stored) {
		if (!(stored instanceof List<?> items)) {
			return Optional.empty();
		}
		return items.stream()
			.filter(item -> item instanceof Map<?, ?> fields && Objects.equals(fields.get(LdapDirectories.ID), id))
			.map(item -> ((Map<?, ?>) item).get(LdapDirectories.BIND_PASSWORD))
			.filter(SecretReference.class::isInstance)
			.map(SecretReference.class::cast)
			.findFirst();
	}

}
