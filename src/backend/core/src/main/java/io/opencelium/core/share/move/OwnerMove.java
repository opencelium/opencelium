package io.opencelium.core.share.move;

/**
 * Gives the resources of a deleted OpenCelium user to a new owner, and removes the ACL entries for the deleted
 * OpenCelium user from the resources of the current tenant.
 */
public final class OwnerMove {

	private final String noun;

	private final MovableResources resources;

	private final NumberedNames names;

	/**
	 * @param noun      the word for a resource of the feature in the message of a failed move, in lower case, for example
	 *                  {@code invoker}
	 * @param resources the resources of the feature
	 * @param names     the rule of the feature for a name that the new owner uses already
	 */
	public OwnerMove(String noun, MovableResources resources, NumberedNames names) {
		this.noun = noun;
		this.resources = resources;
		this.names = names;
	}

	/**
	 * @param userId     the user ID of the OpenCelium user whose resources move
	 * @param newOwnerId the user ID of the new owner
	 * @throws IllegalArgumentException when the 2 user IDs are the same: a move to the old owner would give each resource
	 *                                  a numbered name, because the old owner has each name
	 * @throws IllegalStateException    when other writes stop the move of 1 resource in each try; the
	 *                                  resources that moved before it stay with the new owner, and a second call
	 *                                  continues the move
	 */
	public void move(String userId, String newOwnerId) {
		throw new UnsupportedOperationException("not implemented");
	}

}
