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

/**
 * The rule of the LDAP configuration for a change: the form rules of {@link LdapDirectories}, then a bind with the
 * bind DN and the bind password of the change at the server URLs of the change, in their order and with the timeout
 * of the change. A refused change is not a save, so nothing of it reaches the stored LDAP configuration.
 * <p>
 * An item without a bind password keeps the stored one: the rule reads its plaintext through the secret provider at
 * the moment of the bind, and zeroes the bytes after the bind, also when the bind fails. The settings service keeps a
 * stored bind password only for an item whose server URLs are all stored server URLs of that item, so the kept bind
 * password goes only to a server URL that it was given for. A server that answers and refuses the bind gives the
 * problem {@code ldap-bind-refused}, and no server URL that answers within the timeout gives {@code no-ldap-server}.
 * The problems are fixed codes: no response and no log line shows the bind password, the bind DN or an answer of an
 * LDAP server. An accepted bind of a configuration with a server URL with {@code ldap} writes
 * {@link LdapDirectories#PLAIN_LDAP_WARNING} to the application log, once for each save.
 */
final class LdapDirectoriesBindRule implements SettingRule {

	static final String BIND_REFUSED = "ldap-bind-refused";

	static final String NO_SERVER = "no-ldap-server";

	private static final Log log = LogFactory.getLog(LdapDirectoriesBindRule.class);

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
		return forms.validate(value);
	}

	/**
	 * @param value  the items of a change with the default of each field that an item does not give
	 * @param stored the stored LDAP configurations as a feature reads them, with the secret reference object of the
	 *               bind password, or {@code null}
	 */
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

	/** The problem of the bind with the bind DN and the bind password of 1 item, or empty for an accepted bind. */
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

	/**
	 * The bytes of the bind password of an item: the bind password of the change, or the plaintext of the stored bind
	 * password of the item with the same ID. The caller zeroes them.
	 *
	 * @throws IllegalStateException when the item has no bind password and no stored item with its ID has one: the
	 *                               settings service refuses such an item before it applies the rule
	 */
	private byte[] passwordOf(Map<?, ?> directory, Object stored) {
		if (directory.get(LdapDirectories.BIND_PASSWORD) instanceof String password) {
			return password.getBytes(StandardCharsets.UTF_8);
		}
		return storedPasswordOf(directory.get(LdapDirectories.ID), stored).map(secrets::read)
			.orElseThrow(() -> new IllegalStateException(
					"The LDAP configuration of the change has no bind password and keeps none."));
	}

	/** The secret reference of the bind password of the stored item with the ID, or empty when there is none. */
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
