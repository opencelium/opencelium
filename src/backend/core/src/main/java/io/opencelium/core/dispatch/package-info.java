@ApplicationModule(allowedDependencies = { "auth", "authz", "config", "connector::runs", "monitoring", "proxy::runs",
		"secrets::job-message", "settings", "tenant", "user::username-lookup", "variables::runs", "workflow",
		"workflow::runs" })
package io.opencelium.core.dispatch;

import org.springframework.modulith.ApplicationModule;
