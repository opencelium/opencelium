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

@Component
// Before the runner that ends the setup, which stays the last one.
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
			// A person can change the stored value in the database, and a wrong one must not stop the start. The
			// message of the exception is not in the log, because it can quote the value.
			log.warn("The start could not read the LDAP configuration, so it cannot tell whether a server URL has"
					+ " ldap. Reason: " + ex.getClass().getSimpleName());
		}
	}

}
