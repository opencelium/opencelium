package io.opencelium.common.acl;

/**
 * The order decides what an access level contains. A response of the API has the name of the constant in lower case, so
 * a new name changes the API.
 */
public enum AccessLevel {

	VIEW,

	EXECUTE,

	EDIT,

	DELETE,

	ADMIN;

	public boolean contains(AccessLevel other) {
		return compareTo(other) >= 0;
	}

}
