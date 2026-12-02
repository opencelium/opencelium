package io.opencelium.core.auth.ldap;

import java.time.Duration;
import java.util.Hashtable;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import javax.naming.Context;
import javax.naming.NamingException;
import javax.naming.directory.DirContext;
import javax.naming.directory.InitialDirContext;

/**
 * Binds to an LDAP server with a DN and a password. The client tries the server URLs in their order. The first LDAP
 * answer to the bind ends it: success is an accepted bind, and each other result code is a refusal, so the next server
 * URL gets no bind. No LDAP answer moves the bind to the next server URL: no connection, a TLS handshake that fails or
 * never ends, or no answer within the timeout. Thus an {@code ldaps} server whose certificate the JVM does not trust
 * never gets the password. The client keeps no password after a request.
 * <p>
 * The bind goes through the LDAP provider of the JDK, because it takes the password as bytes: the client hands it the
 * array of the caller without a copy, so no text with the password stays in the memory after the caller zeroes the
 * array. The provider examines the host name of an {@code ldaps} server against its certificate, uses no connection
 * pool, and follows no referral, so the password goes only to the server URL of the request.
 * <p>
 * A server can accept the TCP connection and then never answer, also during the TLS handshake of {@code ldaps}, or it
 * can send its answer so slowly that each read of the provider gets a byte within the timeout. Thus each request runs
 * on a thread of the thread source, and a guard ends the wait for it at the timeout: the caller waits at most the
 * timeout, and then interrupts that thread. While a virtual thread connects or does the TLS handshake, the interrupt
 * closes its socket at once, so a request that is not connected by the timeout never sends the password. The provider
 * reads the answer to the bind on a thread of its own: the interrupt ends the wait of the request for that answer, and
 * the provider then closes the connection.
 * <p>
 * A result holds no message and no cause of the provider, and the client writes no log: the errors of the provider
 * can hold the DN, the address of a server, or a text of the server.
 */
final class LdapClient {

	/** The LDAP provider of the JDK. */
	private static final String CONTEXT_FACTORY = "com.sun.jndi.ldap.LdapCtxFactory";

	/**
	 * The time limit of the provider for the TCP connection, for the TLS handshake and for the answer to the bind, each
	 * on its own, in milliseconds.
	 */
	private static final String CONNECT_TIMEOUT = "com.sun.jndi.ldap.connect.timeout";

	/** The time limit of the provider for each other answer, in milliseconds. */
	private static final String READ_TIMEOUT = "com.sun.jndi.ldap.read.timeout";

	/** The connection pool of the provider, which would keep the password for a later bind. */
	private static final String CONNECTION_POOL = "com.sun.jndi.ldap.connect.pool";

	/**
	 * The start of the message of each error that the provider makes from a result code in an answer of a server. The
	 * type of the error does not tell an answer from no answer: for example, the provider gives the same type for the
	 * result code "protocol error" as for a connection that ended without an answer.
	 */
	private static final String RESULT_CODE_MESSAGE = "[LDAP: error code ";

	private final ThreadFactory threads;

	/**
	 * @param threads the source of the threads of the requests, a source of virtual threads: an interrupt ends the
	 *                socket I/O of a virtual thread at once
	 */
	LdapClient(ThreadFactory threads) {
		this.threads = threads;
	}

	/**
	 * An interrupt of the calling thread ends the bind: the server URLs after the current one get no request, and the
	 * interrupt flag stays set.
	 *
	 * @param serverUrls the server URLs with {@code ldap} or {@code ldaps}, in the order of the tries
	 * @param timeout    the longest wait for 1 answer of 1 server
	 * @param bindDn     the DN of the bind
	 * @param password   the password of the bind; the caller owns the bytes and zeroes them after the call
	 * @return {@link BindResult.Bound} when a server accepts the DN and the password, {@link BindResult.Refused} when
	 *         a server answers with another result code, {@link BindResult.NoServer} when no server URL gives an LDAP
	 *         answer or when an interrupt of the calling thread ends the bind before an answer
	 */
	BindResult bind(List<String> serverUrls, Duration timeout, String bindDn, byte[] password) {
		for (String serverUrl : serverUrls) {
			BindResult result = bindAt(serverUrl, timeout, bindDn, password);
			if (!(result instanceof BindResult.NoServer) || Thread.currentThread().isInterrupted()) {
				return result;
			}
		}
		return new BindResult.NoServer();
	}

	/**
	 * Binds with the bind DN and the bind password, then searches below the search base with the user search filter,
	 * where {@code {0}} is the username with each special character of an LDAP filter encoded, and reads the username
	 * attribute and the email attribute of the LDAP account.
	 *
	 * @param serverUrls   the server URLs with {@code ldap} or {@code ldaps}, in the order of the tries
	 * @param timeout      the longest wait for 1 answer of 1 server
	 * @param bindDn       the bind DN of the LDAP configuration
	 * @param bindPassword the bind password; the caller owns the bytes and zeroes them after the call
	 * @param search       the search base, the user search filter and the attributes of the LDAP configuration
	 * @param username     the username of the login
	 */
	SearchResult search(List<String> serverUrls, Duration timeout, String bindDn, byte[] bindPassword,
			AccountSearch search, String username) {
		throw new UnsupportedOperationException("Not implemented yet.");
	}

	/**
	 * The bind at 1 server URL on a thread of the thread source, with the guard: at the timeout the caller stops the
	 * wait and interrupts the request.
	 *
	 * @return the result of the request; {@link BindResult.NoServer} when the server gave no LDAP answer within the
	 *         timeout, or when the calling thread is interrupted during the wait; its interrupt flag then stays set
	 * @throws IllegalStateException when the request ends with an error that is not an error of the provider; the
	 *                               message names only the type of that error
	 */
	private BindResult bindAt(String serverUrl, Duration timeout, String bindDn, byte[] password) {
		FutureTask<BindResult> request = new FutureTask<>(() -> bindOnce(serverUrl, timeout, bindDn, password));
		threads.newThread(request).start();
		try {
			return request.get(timeout.toNanos(), TimeUnit.NANOSECONDS);
		}
		catch (TimeoutException ex) {
			return new BindResult.NoServer();
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			return new BindResult.NoServer();
		}
		catch (ExecutionException ex) {
			throw new IllegalStateException(
					"The LDAP bind ended with an unexpected " + ex.getCause().getClass().getName() + ".");
		}
		finally {
			request.cancel(true);
		}
	}

	/** 1 bind at 1 server URL, on a new connection that the bind closes again. */
	private static BindResult bindOnce(String serverUrl, Duration timeout, String bindDn, byte[] password) {
		String timeoutMillis = Long.toString(timeout.toMillis());
		Hashtable<String, Object> environment = new Hashtable<>();
		environment.put(Context.INITIAL_CONTEXT_FACTORY, CONTEXT_FACTORY);
		environment.put(Context.PROVIDER_URL, serverUrl);
		environment.put(Context.SECURITY_AUTHENTICATION, "simple");
		environment.put(Context.SECURITY_PRINCIPAL, bindDn);
		environment.put(Context.SECURITY_CREDENTIALS, password);
		environment.put(Context.REFERRAL, "ignore");
		environment.put(CONNECTION_POOL, "false");
		environment.put(CONNECT_TIMEOUT, timeoutMillis);
		environment.put(READ_TIMEOUT, timeoutMillis);
		DirContext context;
		try {
			context = new InitialDirContext(environment);
		}
		catch (NamingException ex) {
			return isAnswerOfTheServer(ex) ? new BindResult.Refused() : new BindResult.NoServer();
		}
		close(context);
		return new BindResult.Bound();
	}

	/**
	 * @return {@code true} when the provider made the error from a result code in an answer of the server; the client
	 *         reads only the start of the message and passes on no part of it
	 */
	private static boolean isAnswerOfTheServer(NamingException ex) {
		return ex.getExplanation() != null && ex.getExplanation().startsWith(RESULT_CODE_MESSAGE);
	}

	/** Closes the connection of an accepted bind; the bind is done, so an error of the close changes no result. */
	private static void close(DirContext context) {
		try {
			context.close();
		}
		catch (NamingException ex) {
			// The server accepted the bind before the close, and a failed close does not change that.
		}
	}

}
