@ApplicationModule(allowedDependencies = { "auth", "authz", "config", "icon", "settings", "share", "share::move",
		"tenant", "user::owned-resources", "user::username-lookup" })
package io.opencelium.core.invoker;

import org.springframework.modulith.ApplicationModule;
