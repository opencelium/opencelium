package io.opencelium.core.icon;

/**
 * The kinds of subject that have an icon. The path of the icon endpoint names the kind, and the feature of each kind
 * gives the access rule of its subjects through {@link IconAccess}.
 */
public enum IconKind {

	/** The OpenCelium users of the tenant. */
	USERS("users"),

	/** The invokers of the tenant, each by its invoker key. */
	INVOKERS("invokers");

	private final String pathSegment;

	IconKind(String pathSegment) {
		this.pathSegment = pathSegment;
	}

	/**
	 * @return the name of the kind in the path of the icon endpoint, which is also the start of the document ID of each
	 *         icon of the kind
	 */
	public String pathSegment() {
		return pathSegment;
	}

}
