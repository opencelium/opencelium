/**
 * The secrets: the secret storage, the keys that encrypt it, and the TOTP codes.
 * <p>
 * The annotation names each other feature that this one can use; the build fails on a use of any other. The
 * sub-package of the keys is private to this feature, except for 2 small groups of types: the token signature, which
 * only the authentication names, and the root-key operations, which only the setup names.
 */
@ApplicationModule(allowedDependencies = { "config", "config::mongo", "tenant" })
package io.opencelium.core.secrets;

import org.springframework.modulith.ApplicationModule;
