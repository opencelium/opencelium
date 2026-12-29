package io.opencelium.core.icon;

/**
 * The kinds of subject that have an icon. The feature of each kind gives the access rule of its subjects through
 * {@link IconAccess}.
 */
public enum IconKind {

	USERS("users"),

	/** The ID of the subject is the invoker key. */
	INVOKERS("invokers");

	private final String pathSegment;

	IconKind(String pathSegment) {
		this.pathSegment = pathSegment;
	}

	/** @return the name in the path of the icon endpoint, and the start of the document ID of each stored icon */
	public String pathSegment() {
		return pathSegment;
	}

}
