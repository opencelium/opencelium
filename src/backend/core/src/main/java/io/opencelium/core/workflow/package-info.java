@ApplicationModule(allowedDependencies = { "auth", "authz", "config", "settings", "share", "share::move", "tenant",
		"tenant::json", "connector::workflows", "invoker::legacy-names", "user::owned-resources",
		"user::username-lookup", "variables::workflows", "variables::in-use" })
package io.opencelium.core.workflow;

import org.springframework.modulith.ApplicationModule;
