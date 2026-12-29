@ApplicationModule(allowedDependencies = { "auth", "authz", "config", "dispatch", "monitoring",
		"tenant", "tenant::json", "user::username-lookup", "workflow", "workflow::triggers" })
package io.opencelium.core.trigger;

import org.springframework.modulith.ApplicationModule;
