package io.opencelium.core.variables.store;

import org.springframework.stereotype.Service;

import io.opencelium.core.user.OwnedResources;

/** A moved global variable needs no new name: a name is unique in the tenant, and not only for its owner. */
@Service
final class GlobalVariableMove implements OwnedResources {

	private final GlobalVariableRepository variables;

	GlobalVariableMove(GlobalVariableRepository variables) {
		this.variables = variables;
	}

	@Override
	public void move(String userId, String newOwnerId) {
		variables.moveToOwner(userId, newOwnerId);
		// Last: before the move, core refuses an ACL entry for the old owner, and after it a share can add one.
		variables.removeUserEntries(userId);
	}

}
