@ApplicationModule(allowedDependencies = { "authz", "config", "icon", "secrets", "secrets::token-signature",
		"settings", "tenant", "user" })
package io.opencelium.core.auth;

import org.springframework.modulith.ApplicationModule;
