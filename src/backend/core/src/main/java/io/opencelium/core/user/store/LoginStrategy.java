package io.opencelium.core.user.store;

public enum LoginStrategy {

	LOCAL("local"),

	LDAP("ldap"),

	OIDC("oidc");

	private final String code;

	LoginStrategy(String code) {
		this.code = code;
	}

	public String code() {
		return code;
	}

}
