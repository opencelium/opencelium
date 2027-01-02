@ApplicationModule(allowedDependencies = { "authz", "config", "secrets::core-public-key", "settings",
		"user::username-lookup" })
package io.opencelium.core.workers;

import org.springframework.modulith.ApplicationModule;
