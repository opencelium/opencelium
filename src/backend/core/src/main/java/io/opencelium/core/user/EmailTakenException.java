package io.opencelium.core.user;

/**
 * A login must make a new OpenCelium user with an email, and another OpenCelium user of the tenant has that email:
 * core makes no user, so the email stays with its owner. For an OIDC login it is the verified email of the ID token,
 * for an LDAP login the email of the LDAP account. The message holds no value of the user, no claim of the ID token
 * and no value of the LDAP account, so a log line with it holds no personal data.
 */
public final class EmailTakenException extends RuntimeException {

	public EmailTakenException() {
		super("Another OpenCelium user has the email of the new OpenCelium user of the login.");
	}

}
