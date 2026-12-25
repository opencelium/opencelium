/**
 * The secrets: the secret storage, the keys that encrypt it, the TOTP codes, and the seal of the job messages.
 * <p>
 * The annotation names each other feature that this one can use; the build fails on a use of any other. The
 * sub-packages {@code keys} and {@code run} are private to this feature, except for 3 small groups of types: the token
 * signature, which only the authentication names, the root-key operations, which only the setup names, and the seal of a
 * job message with the encryption of its secrets, which only the feature that starts the runs names.
 */
@ApplicationModule(allowedDependencies = { "config", "config::mongo", "tenant" })
package io.opencelium.core.secrets;

import org.springframework.modulith.ApplicationModule;
