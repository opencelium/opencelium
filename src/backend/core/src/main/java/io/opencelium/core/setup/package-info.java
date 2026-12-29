@ApplicationModule(allowedDependencies = { "config", "config::mongo", "secrets::root-key", "tenant", "user",
		"user::admin-lookup" })
package io.opencelium.core.setup;

import org.springframework.modulith.ApplicationModule;
