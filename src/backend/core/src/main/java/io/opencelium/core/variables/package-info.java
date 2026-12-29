@ApplicationModule(allowedDependencies = { "auth", "authz", "config", "share", "tenant", "tenant::json",
		"user::owned-resources", "user::username-lookup" })
package io.opencelium.core.variables;

import org.springframework.modulith.ApplicationModule;
