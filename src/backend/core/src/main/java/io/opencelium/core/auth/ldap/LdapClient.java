package io.opencelium.core.auth.ldap;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.ThreadFactory;

/**
 * Binds to an LDAP server with a DN and a password. The client tries the server URLs in their order. The first LDAP
 * answer to the bind ends it: success is an accepted bind, and each other result code is a refusal, so the next server
 * URL gets no bind. No LDAP answer moves the bind to the next server URL: no connection, a TLS handshake that fails or
 * never ends, or no answer within the timeout. Thus an {@code ldaps} server whose certificate the JVM does not trust
 * never gets the password. The client keeps no password after a request.
 * <p>
 * A server can accept the TCP connection and then never answer, also during the TLS handshake of {@code ldaps}. A
 * guard on a thread of the thread source thus ends the wait of each request at the timeout.
 */
final class LdapClient {

	private final ThreadFactory threads;

	/**
	 * @param threads the source of the threads of the guard that ends the wait of a request at the timeout
	 */
	LdapClient(ThreadFactory threads) {
		this.threads = threads;
	}

	/**
	 * @param serverUrls the server URLs with {@code ldap} or {@code ldaps}, in the order of the tries
	 * @param timeout    the longest wait for 1 answer of 1 server
	 * @param bindDn     the DN of the bind
	 * @param password   the password of the bind; the caller owns the bytes and zeroes them after the call
	 * @return {@link BindResult.Bound} when a server accepts the DN and the password, {@link BindResult.Refused} when
	 *         a server answers with another result code, {@link BindResult.NoServer} when no server URL gives an LDAP
	 *         answer
	 */
	BindResult bind(List<String> serverUrls, Duration timeout, String bindDn, byte[] password) {
		throw new UnsupportedOperationException("The LDAP bind is not implemented yet.");
	}

}
