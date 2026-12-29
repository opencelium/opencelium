/**
 * The rules of a share that each resource with an ACL has in common. The feature of each resource implements
 * {@link io.opencelium.core.share.SharedResource} on its own collection. This feature knows no resource, so the
 * dependencies go from the features of the resources to this one and never back.
 */
@ApplicationModule(allowedDependencies = { "auth", "authz", "config", "user::username-lookup" })
package io.opencelium.core.share;

import org.springframework.modulith.ApplicationModule;
