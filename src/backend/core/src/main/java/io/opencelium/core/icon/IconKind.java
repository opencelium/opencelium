package io.opencelium.core.icon;

public enum IconKind {

	USERS("users"),

	INVOKERS("invokers");

	private final String pathSegment;

	IconKind(String pathSegment) {
		this.pathSegment = pathSegment;
	}

	/** Also the start of the document ID of each stored icon. */
	public String pathSegment() {
		return pathSegment;
	}

}
