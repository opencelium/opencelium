package io.opencelium.core.variables.store;

import org.springframework.stereotype.Service;

import io.opencelium.core.user.OwnedResources;

/**
 * Gives the global variables of a deleted OpenCelium user to a new owner, and removes the ACL entries for the deleted
 * OpenCelium user from the global variables of the current tenant.
 * <p>
 * The name of a global variable is unique in the tenant, so the new owner never has another global variable with the
 * name of a moved one. Each moved global variable thus keeps its name and its revision number, and each workflow that
 * names it stays correct. The move also keeps the value or the secret, the addresses, the description, the workflow limit
 * and the other ACL entries. It removes the ACL entry for the new owner, because the owner has the access level
 * {@code admin} without an entry.
 * <p>
 * A moved secret needs no mark for its new owner, who does not know the value: a change with a new address must give the
 * value again from each sender, also from the owner, so the new owner cannot send the secret to another place.
 * <p>
 * The removal of the ACL entries comes after the move, so that it also reaches the moved global variables. Each of the 2
 * updates matches only what is still to do, so a second call with the same 2 user IDs completes a call that stopped.
 * <p>
 * No update has a condition of the access control: only the delete of an OpenCelium user calls this, and its sender
 * passes the rule "tenant admin", which gives the access level {@code admin} on each global variable of the current
 * tenant. The tenant limit of the tenant-document access applies to each of them.
 */
@Service
final class GlobalVariableMove implements OwnedResources {

	private final GlobalVariableRepository variables;

	/** @param variables the global variables of the current tenant */
	GlobalVariableMove(GlobalVariableRepository variables) {
		this.variables = variables;
	}

	@Override
	public void move(String userId, String newOwnerId) {
		variables.moveToOwner(userId, newOwnerId);
		variables.removeUserEntries(userId);
	}

}
