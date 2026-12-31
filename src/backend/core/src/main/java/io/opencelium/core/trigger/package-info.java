@ApplicationModule(allowedDependencies = { "auth", "authz", "config", "dispatch", "dispatch::triggers", "monitoring",
		"secrets::call-signature", "settings", "tenant", "tenant::json", "user::username-lookup", "workflow",
		"workflow::triggers" })
package io.opencelium.core.trigger;

import org.springframework.modulith.ApplicationModule;
