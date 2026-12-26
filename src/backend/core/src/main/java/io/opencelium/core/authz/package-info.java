/**
 * Authorization: the roles and the permission rules of the endpoints. The rule "installation admin" and the rule
 * "tenant admin" with the stored sender read the lock state and the roles of the sender from the database through a
 * contract that this feature declares and the users feature implements. The rule "member" and the rule of the icon of
 * an OpenCelium user read the sender through the same contract, only to refuse a sender that was deleted after its
 * login. This feature also holds the access control of a resource with an ACL: the access level of the sender, from the
 * owner and the ACL entries of the resource and from the rule "tenant admin" (with the stored sender for an operation
 * that needs the access level admin), the same access rule as a condition of a query on the stored form of the
 * resource, the names of that stored form with the condition that matches the stored entry of 1 OpenCelium user, the
 * mapping between the stored form and the access rule with the build of a changed stored list, the refusal of an
 * access level that is too low, the check of the stored sender for a change whose effect stays after the session JWT
 * expires, and for a run the lock state and the access levels of the owner of the workflow and the lock state of the
 * sender.
 * <p>
 * The annotation names each other feature that this one can use; the build fails on a use of any other.
 */
@ApplicationModule(allowedDependencies = "config")
package io.opencelium.core.authz;

import org.springframework.modulith.ApplicationModule;
