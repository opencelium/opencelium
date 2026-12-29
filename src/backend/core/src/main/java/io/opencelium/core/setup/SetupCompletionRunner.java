package io.opencelium.core.setup;

import java.util.Optional;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Component;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.config.DeploymentMode;
import io.opencelium.core.config.OpenCeliumProperties;
import io.opencelium.core.setup.steps.AdminMarkerDocument;
import io.opencelium.core.setup.steps.AdminMarkerRepository;
import io.opencelium.core.setup.steps.SetupContext;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.user.AdminAlreadyExistsException;
import io.opencelium.core.user.CreateAdminCommand;
import io.opencelium.core.user.UserService;

@Component
@Order(Ordered.LOWEST_PRECEDENCE)
class SetupCompletionRunner implements ApplicationRunner {

	private static final TenantId TENANT = TenantId.SELF_HOST;

	private static final Log log = LogFactory.getLog(SetupCompletionRunner.class);

	private final AdminMarkerRepository markers;

	private final UserService users;

	private final TenantRunner tenants;

	private final DeploymentMode mode;

	SetupCompletionRunner(AdminMarkerRepository markers, UserService users, TenantRunner tenants,
			OpenCeliumProperties properties) {
		this.markers = markers;
		this.users = users;
		this.tenants = tenants;
		this.mode = properties.deploymentMode();
	}

	@Override
	public void run(ApplicationArguments args) {
		// In the cloud mode, the Service Portal owns the users.
		if (mode != DeploymentMode.SELF_HOST) {
			return;
		}
		tenants.run(TENANT, this::makeTheFirstAdmin);
	}

	/**
	 * A tenant with users and no admin gets no default admin: an admin that a person deleted must not come back with
	 * the fixed admin password.
	 */
	private void makeTheFirstAdmin() {
		Optional<AdminMarkerDocument> marker = markers.findById(TENANT.value());
		if (marker.isPresent()) {
			makeAdminFromMarker(marker.get().adminUsername());
		}
		else if (!users.anyUserExists()) {
			makeDefaultAdmin();
		}
	}

	private void makeAdminFromMarker(String username) {
		if (!users.adminExists()) {
			if (username == null || username.isBlank()) {
				throw new IllegalStateException("The admin marker '" + TENANT + "' in the collection "
						+ AdminMarkerDocument.COLLECTION + " has no " + AdminMarkerDocument.ADMIN_USERNAME + ". Set "
						+ AdminMarkerDocument.ADMIN_USERNAME + " in that document, or run the setup again.");
			}
			if (createAdmin(username)) {
				log.info("Made the admin '" + username + "' from the admin marker of the setup");
			}
		}
		// Last: a start that stops before the admin exists keeps the marker, and the next start makes the admin.
		markers.deleteById(TENANT.value());
	}

	private void makeDefaultAdmin() {
		String username = SetupContext.DEFAULT_ADMIN_USERNAME;
		if (createAdmin(username)) {
			// A warning, so that a log filter keeps it: the admin password is public until the admin changes it.
			log.warn("Made the default admin '" + username + "' with the first admin password of the documentation;"
					+ " log in at " + SetupContext.LOGIN_PAGE + " and change it");
		}
	}

	private boolean createAdmin(String username) {
		try {
			users.createAdmin(new CreateAdminCommand(username, SetupContext.FIRST_ADMIN_PASSWORD.toCharArray()));
			return true;
		}
		catch (AdminAlreadyExistsException | DuplicateKeyException ex) {
			if (!users.adminExists()) {
				throw new IllegalStateException("Cannot make the admin '" + username + "': a user of the tenant '"
						+ TENANT + "' that is not an admin has this username. Run the setup again with another admin"
						+ " username.", ex);
			}
			log.info("The admin exists: another process that starts the application made it");
			return false;
		}
	}

}
