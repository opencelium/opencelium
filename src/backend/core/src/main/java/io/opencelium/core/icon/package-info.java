/**
 * The icons: the 1 icon endpoint for each kind of subject, the clean PNG copy of an uploaded image with its
 * fingerprint, and the {@code icons} collection. The feature knows no subject: the feature of each kind gives the
 * access rule of its subjects through the access contract of this package, and 1 fixed list selects the access
 * implementation of a kind.
 * <p>
 * The annotation names each other feature that this one can use; the build fails on a use of any other. The features
 * of the subjects and the authentication use this feature, so this feature uses none of them: the endpoint takes the
 * user ID of the sender from the name of the principal.
 */
@ApplicationModule(allowedDependencies = { "config", "tenant" })
package io.opencelium.core.icon;

import org.springframework.modulith.ApplicationModule;
