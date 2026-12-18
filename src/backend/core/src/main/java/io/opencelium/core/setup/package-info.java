/**
 * The setup: the wizard that runs before the first start, and the runner that completes the setup after it.
 * <p>
 * The annotation names each other feature that this one can use; the build fails on a use of any other. Of the keys,
 * this feature gets only the root-key operations.
 */
@ApplicationModule(allowedDependencies = { "config", "config::mongo", "secrets::root-key", "tenant", "user",
		"user::admin-lookup" })
package io.opencelium.core.setup;

import org.springframework.modulith.ApplicationModule;
