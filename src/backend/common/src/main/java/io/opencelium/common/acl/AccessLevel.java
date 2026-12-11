package io.opencelium.common.acl;

/**
 * The access levels of a resource with an ACL, from the lowest to the highest. Each access level contains each lower
 * access level, so an OpenCelium user with {@link #EDIT} can also do what {@link #VIEW} and {@link #EXECUTE} permit.
 * The order is a contract for each resource with an ACL; a resource names the access levels that it accepts, for
 * example an invoker has no {@link #EXECUTE}, because only a connector and a workflow run.
 */
public enum AccessLevel {

	/** Read the resource. */
	VIEW,

	/** Run the resource. */
	EXECUTE,

	/** Change the resource. */
	EDIT,

	/** Delete the resource. */
	DELETE,

	/** Read and change the ACL entries of the resource. */
	ADMIN;

	/**
	 * @param other another access level, for example the access level that an operation needs
	 * @return {@code true} when this access level is the other one or higher in the order of the access levels
	 */
	public boolean contains(AccessLevel other) {
		throw new UnsupportedOperationException();
	}

}
