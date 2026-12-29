/**
 * The icons of the subjects. The feature knows no subject: the feature of each kind gives the access rule of its
 * subjects through {@link io.opencelium.core.icon.IconAccess}.
 * <p>
 * The features of the subjects and the authentication use this feature, so this feature uses none of them: the endpoint
 * takes the user ID of the sender from the name of the principal.
 */
@ApplicationModule(allowedDependencies = { "config", "tenant" })
package io.opencelium.core.icon;

import org.springframework.modulith.ApplicationModule;
