package io.opencelium.core.user.store;

/** The login strategy with which an OpenCelium user logs in, as its user document shows it. */
public enum LoginStrategy {

	/** The OpenCelium user logs in with the username or the email and a password that core keeps as a hash. */
	LOCAL("local"),

	/** The OpenCelium user logs in with the password of its LDAP account: its user document holds an LDAP link. */
	LDAP("ldap"),

	/** The OpenCelium user logs in at an IdP: its user document holds an OIDC link. */
	OIDC("oidc");

	private final String code;

	LoginStrategy(String code) {
		this.code = code;
	}

	/** @return the name of the login strategy in a response: a fixed text, never the name of the constant */
	public String code() {
		return code;
	}

}
