package io.opencelium.core.auth.ldap;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import io.opencelium.core.config.DeploymentMode;
import io.opencelium.core.config.OpenCeliumProperties;
import io.opencelium.core.settings.SettingReader;

/**
 * Writes {@link LdapDirectories#PLAIN_LDAP_WARNING} to the application log at each start while the stored LDAP
 * configuration has a server URL with {@code ldap}, so that the warning of a save does not stay the only one. The
 * cloud mode has no LDAP login strategy, so a start there reads nothing and writes nothing.
 * <p>
 * The stored value is data that a person can change in the database, so the warning never
 * stops a start. When the read of the LDAP configuration fails, the start writes a warning with a fixed text, because
 * it cannot tell whether a server URL has {@code ldap}; the text holds no part of the stored value. The runner comes
 * before the runner that ends the setup, which stays last.
 */
@Component
@Order(Ordered.LOWEST_PRECEDENCE - 1)
class LdapStartWarning implements ApplicationRunner {

	private static final Log log = LogFactory.getLog(LdapStartWarning.class);

	private final DeploymentMode mode;

	private final SettingReader settings;

	LdapStartWarning(OpenCeliumProperties properties, SettingReader settings) {
		this.mode = properties.deploymentMode();
		this.settings = settings;
	}

	@Override
	public void run(ApplicationArguments args) {
		if (mode != DeploymentMode.SELF_HOST) {
			return;
		}
		try {
			if (LdapDirectories.hasPlainServerUrl(settings.items(LdapDirectories.KEY))) {
				log.warn(LdapDirectories.PLAIN_LDAP_WARNING);
			}
		}
		catch (RuntimeException ex) {
			log.warn("The start could not read the LDAP configuration, so it cannot tell whether a server URL has"
					+ " ldap. Reason: " + ex.getClass().getSimpleName());
		}
	}

}
