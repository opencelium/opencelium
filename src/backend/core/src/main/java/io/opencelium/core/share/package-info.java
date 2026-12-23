/**
 * The share of 1 resource with an ACL: the read of the owner and the ACL entries with usernames, and the set, the
 * change and the removal of 1 ACL entry for 1 OpenCelium user or for each OpenCelium user of the tenant. The feature
 * holds the rules that each resource with an ACL has in common: the body of an access change, the OpenCelium user that
 * the body names, the owner rule, the new stored list and the tries of its conditional replace, the log line of a
 * change, and the 4 errors of a refused request.
 * <p>
 * <b>API for other features:</b> the share service, the contract {@code SharedResource} with the stored ACL that it
 * gives, and the values of the operations: the read form, the result and the errors. The feature of each resource with
 * an ACL implements the contract on its own collection and keeps its endpoints and its error of an unknown key. This
 * feature knows no resource, so the dependencies go from the features of the resources to this one and never back.
 * <p>
 * <b>Part, open under its own name:</b> {@code move}, the steps of the move of the resources of 1 OpenCelium user to a
 * new owner, for the features whose resource names are unique for their owner. The name {@code share::move} opens it.
 * <p>
 * The annotation names each other feature that this one can use; the build fails on a use of any other.
 */
@ApplicationModule(allowedDependencies = { "auth", "authz", "config", "user::username-lookup" })
package io.opencelium.core.share;

import org.springframework.modulith.ApplicationModule;
