@ApplicationModule(allowedDependencies = { "auth", "authz", "config", "proxy", "proxy::runs", "share", "share::move",
		"tenant", "user::owned-resources", "user::username-lookup", "invoker::connectors", "invoker::in-use",
		"variables::connectors" })
package io.opencelium.core.connector;

import org.springframework.modulith.ApplicationModule;
