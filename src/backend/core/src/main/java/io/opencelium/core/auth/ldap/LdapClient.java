package io.opencelium.core.auth.ldap;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Hashtable;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import javax.naming.Context;
import javax.naming.InvalidNameException;
import javax.naming.NamingEnumeration;
import javax.naming.NamingException;
import javax.naming.PartialResultException;
import javax.naming.SizeLimitExceededException;
import javax.naming.directory.Attribute;
import javax.naming.directory.Attributes;
import javax.naming.directory.DirContext;
import javax.naming.directory.InitialDirContext;
import javax.naming.directory.InvalidSearchFilterException;
import javax.naming.directory.SearchControls;
import javax.naming.ldap.LdapName;

import org.springframework.ldap.support.LdapEncoder;

/**
 * Binds to an LDAP server with a DN and a password, and searches the LDAP account of a username. The client tries the
 * server URLs in their order. The first LDAP answer to the bind ends it: success is an accepted bind, and each other
 * result code is a refusal, so the next server URL gets no bind. No LDAP answer moves the bind to the next server URL:
 * no connection, a TLS handshake that fails or never ends, or no answer within the timeout. Thus an {@code ldaps}
 * server whose certificate the JVM does not trust never gets the password. The client keeps no password after a
 * request. An empty password is not a password: a bind with it is an unauthenticated bind, which many LDAP servers
 * accept, so the client refuses it and sends nothing.
 * <p>
 * The bind goes through the LDAP provider of the JDK, because it takes the password as bytes: the client hands it the
 * array of the caller without a copy, so no text with the password stays in the memory after the caller zeroes the
 * array. The provider examines the host name of an {@code ldaps} server against its certificate, uses no connection
 * pool, and follows no referral, so the password goes only to the server URL of the request.
 * <p>
 * A search binds with the bind DN on a new connection, and then searches below the user search base with the user
 * search filter. The username is a value in the filter and never a part of it: the filter encoder of Spring LDAP
 * encodes each special character of an LDAP filter before the username replaces {@code {0}}. The search asks for at
 * most 2 LDAP accounts, because 2 are enough to tell 1 from more than 1. The same rules of the server URLs apply as for
 * a bind, for the bind and for the search: an answer ends the search, and only no answer moves it to the next server
 * URL. The client gives the search base to the provider as a DN, so that a {@code /} in a value of the DN stays a part
 * of that value. A search base that is not a DN, and a user search filter that the provider cannot parse, are faults of
 * the LDAP configuration and not of a server: they give a refusal, as an error result of the search does, and no
 * further server URL gets a request. A referral as the answer to the search is such an error result too: the server
 * does not hold the search base. The references that come with the results of a successful search are no error result:
 * the client keeps the results that it read. A search base with a bad escape or a bad hex value is not a DN either,
 * although the JDK refuses it with another type of error.
 * <p>
 * A server can accept the TCP connection and then never answer, also during the TLS handshake of {@code ldaps}, or it
 * can send its answer so slowly that each read of the provider gets a byte within the timeout. Thus each request runs
 * on a thread of the thread source, and a guard ends the wait for it: the caller waits at most the timeout for each
 * request to 1 server, and then interrupts that thread. While a virtual thread connects or does the TLS handshake, the
 * interrupt closes its socket at once, so a request that is not connected by the timeout never sends the password.
 * The provider reads the answer to the bind on a thread of its own: the interrupt ends the wait of the request for
 * that answer, and the provider then closes the connection.
 * <p>
 * A call can also have a total wait for all its server URLs together, so that a caller can limit the time of a call
 * whatever the number of server URLs. The total wait starts with the call. The guard at each server URL then waits
 * for the shorter of the wait of that server URL and the rest of the total wait, and a server URL after the end of the
 * total wait gets no request. The client measures the total wait with the monotonic clock of the JVM, because the
 * waits that it limits, those of the provider and of the guard, run on that real time too.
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

	/** The most LDAP accounts that a search reads: 2 tell exactly 1 LDAP account from more than 1. */
	private static final long MOST_MATCHES = 2;

	/** The requests of a search to 1 server, each with its own timeout: the bind with the bind DN and the search. */
	private static final int REQUESTS_OF_A_SEARCH = 2;

	/**
	 * The total wait of a call that has none, the longest that a count of nanoseconds holds: no wait at a server URL
	 * reaches it, so the timeout alone limits each server URL. The sum of the waits of the server URLs would not do: the
	 * start of the thread at each server URL adds a little time, and the last server URL would get less than its wait.
	 */
	private static final Duration NO_TOTAL_WAIT = Duration.ofNanos(Long.MAX_VALUE);

	private final ThreadFactory threads;

	/**
	 * @param threads the source of the threads of the requests, a source of virtual threads: an interrupt ends the
	 *                socket I/O of a virtual thread at once
	 */
	LdapClient(ThreadFactory threads) {
		this.threads = threads;
	}

	/**
	 * A bind without a total wait: the timeout alone limits the wait at each server URL. An interrupt of the calling
	 * thread ends the bind: the server URLs after the current one get no request, and the interrupt flag stays set.
	 *
	 * @param serverUrls the server URLs with {@code ldap} or {@code ldaps}, in the order of the tries
	 * @param timeout    the longest wait for 1 answer of 1 server
	 * @param bindDn     the DN of the bind
	 * @param password   the password of the bind; the caller owns the bytes and zeroes them after the call
	 * @return {@link BindResult.Bound} when a server accepts the DN and the password, {@link BindResult.Refused} when
	 *         a server answers with another result code or the password is empty, {@link BindResult.NoServer} when no
	 *         server URL gives an LDAP answer or when an interrupt of the calling thread ends the bind before an answer
	 */
	BindResult bind(List<String> serverUrls, Duration timeout, String bindDn, byte[] password) {
		return bind(serverUrls, timeout, NO_TOTAL_WAIT, bindDn, password);
	}

	/**
	 * A bind as {@link #bind(List, Duration, String, byte[])}, inside a total wait for all its server URLs: the wait at
	 * each server URL ends at the timeout or at the end of the total wait, and a server URL after the end of the total
	 * wait gets no request.
	 *
	 * @param serverUrls the server URLs with {@code ldap} or {@code ldaps}, in the order of the tries
	 * @param timeout    the longest wait for 1 answer of 1 server
	 * @param totalWait  the longest wait of the whole bind, for all server URLs together; a wait that is not positive
	 *                   sends no request
	 * @param bindDn     the DN of the bind
	 * @param password   the password of the bind; the caller owns the bytes and zeroes them after the call
	 * @return the results of {@link #bind(List, Duration, String, byte[])}; {@link BindResult.NoServer} also when the
	 *         total wait ends before an LDAP answer
	 */
	BindResult bind(List<String> serverUrls, Duration timeout, Duration totalWait, String bindDn, byte[] password) {
		long start = System.nanoTime();
		if (password.length == 0) {
			return new BindResult.Refused();
		}
		for (String serverUrl : serverUrls) {
			long wait = waitAtNextServer(timeout, totalWait, start);
			if (wait <= 0) {
				break;
			}
			BindResult result = guarded(() -> bindOnce(serverUrl, timeout, bindDn, password), wait,
					new BindResult.NoServer());
			if (!(result instanceof BindResult.NoServer) || Thread.currentThread().isInterrupted()) {
				return result;
			}
		}
		return new BindResult.NoServer();
	}

	/**
	 * Binds with the bind DN and the bind password, then searches below the search base with the user search filter,
	 * where {@code {0}} is the username with each special character of an LDAP filter encoded, and reads the username
	 * attribute and the email attribute of the LDAP account. The search has no total wait: the timeouts alone limit the
	 * wait at each server URL. An interrupt of the calling thread ends the search as it ends a bind.
	 *
	 * @param serverUrls   the server URLs with {@code ldap} or {@code ldaps}, in the order of the tries
	 * @param timeout      the longest wait for 1 answer of 1 server
	 * @param bindDn       the bind DN of the LDAP configuration
	 * @param bindPassword the bind password; the caller owns the bytes and zeroes them after the call
	 * @param search       the search base, the user search filter and the attributes of the LDAP configuration
	 * @param username     the username of the login
	 * @return {@link SearchResult.Found} when exactly 1 LDAP account with the username attribute matches,
	 *         {@link SearchResult.NoAccount} for 0 or more than 1, {@link SearchResult.Refused} when a server refuses
	 *         the bind, when the bind password is empty, when a server answers the search with an error result, when
	 *         the search base is not a DN, without a request, or when the provider cannot parse the user search filter,
	 *         {@link SearchResult.NoServer} when no server URL gives an LDAP answer
	 */
	SearchResult search(List<String> serverUrls, Duration timeout, String bindDn, byte[] bindPassword,
			AccountSearch search, String username) {
		return search(serverUrls, timeout, NO_TOTAL_WAIT, bindDn, bindPassword, search, username);
	}

	/**
	 * A search as {@link #search(List, Duration, String, byte[], AccountSearch, String)}, inside a total wait for all
	 * its server URLs: the wait at each server URL ends at its timeouts or at the end of the total wait, and a server
	 * URL after the end of the total wait gets no request.
	 *
	 * @param serverUrls   the server URLs with {@code ldap} or {@code ldaps}, in the order of the tries
	 * @param timeout      the longest wait for 1 answer of 1 server
	 * @param totalWait    the longest wait of the whole search, for all server URLs together; a wait that is not
	 *                     positive sends no request
	 * @param bindDn       the bind DN of the LDAP configuration
	 * @param bindPassword the bind password; the caller owns the bytes and zeroes them after the call
	 * @param search       the search base, the user search filter and the attributes of the LDAP configuration
	 * @param username     the username of the login
	 * @return the results of {@link #search(List, Duration, String, byte[], AccountSearch, String)};
	 *         {@link SearchResult.NoServer} also when the total wait ends before an LDAP answer
	 */
	SearchResult search(List<String> serverUrls, Duration timeout, Duration totalWait, String bindDn,
			byte[] bindPassword, AccountSearch search, String username) {
		long start = System.nanoTime();
		if (bindPassword.length == 0) {
			return new SearchResult.Refused();
		}
		Optional<LdapName> base = AccountSearch.dnOf(search.base());
		if (base.isEmpty()) {
			return new SearchResult.Refused();
		}
		String filter = search.filter().replace(AccountSearch.USERNAME_PLACEHOLDER, LdapEncoder.filterEncode(username));
		Duration requestsWait = timeout.multipliedBy(REQUESTS_OF_A_SEARCH);
		for (String serverUrl : serverUrls) {
			long wait = waitAtNextServer(requestsWait, totalWait, start);
			if (wait <= 0) {
				break;
			}
			SearchResult result = guarded(
					() -> searchOnce(serverUrl, timeout, bindDn, bindPassword, base.get(), search, filter), wait,
					new SearchResult.NoServer());
			if (!(result instanceof SearchResult.NoServer) || Thread.currentThread().isInterrupted()) {
				return result;
			}
		}
		return new SearchResult.NoServer();
	}

	/**
	 * Binds with the bind DN and the bind password, then searches below the group search base with the group search
	 * filter, where {@code {0}} is the DN of the LDAP account with each special character of an LDAP filter encoded,
	 * and gives the DN of each group that it finds. The same rules of the server URLs, of the timeout and of the total
	 * wait apply as for {@link #search(List, Duration, Duration, String, byte[], AccountSearch, String)}.
	 *
	 * @param serverUrls   the server URLs with {@code ldap} or {@code ldaps}, in the order of the tries
	 * @param timeout      the longest wait for 1 answer of 1 server
	 * @param totalWait    the longest wait of the whole search, for all server URLs together; a wait that is not
	 *                     positive sends no request
	 * @param bindDn       the bind DN of the LDAP configuration
	 * @param bindPassword the bind password; the caller owns the bytes and zeroes them after the call
	 * @param search       the group search base and the group search filter of the LDAP configuration
	 * @param accountDn    the DN of the LDAP account whose groups the search finds
	 * @return {@link GroupSearchResult.Groups} when a server answers the search, {@link GroupSearchResult.Refused} when
	 *         a server refuses the bind or answers the search with an error result, {@link GroupSearchResult.NoServer}
	 *         when no server URL gives an LDAP answer, also when the total wait ends before an LDAP answer
	 */
	GroupSearchResult searchGroups(List<String> serverUrls, Duration timeout, Duration totalWait, String bindDn,
			byte[] bindPassword, GroupSearch search, String accountDn) {
		long start = System.nanoTime();
		if (bindPassword.length == 0) {
			return new GroupSearchResult.Refused();
		}
		Optional<LdapName> parsedBase = AccountSearch.dnOf(search.base());
		if (parsedBase.isEmpty()) {
			return new GroupSearchResult.Refused();
		}
		LdapName base = parsedBase.get();
		String filter = search.filter()
			.replace(GroupSearch.ACCOUNT_DN_PLACEHOLDER, LdapEncoder.filterEncode(accountDn));
		Duration requestsWait = timeout.multipliedBy(REQUESTS_OF_A_SEARCH);
		for (String serverUrl : serverUrls) {
			long wait = waitAtNextServer(requestsWait, totalWait, start);
			if (wait <= 0) {
				break;
			}
			GroupSearchResult result = guarded(() -> groupsOnce(serverUrl, timeout, bindDn, bindPassword, base, filter),
					wait, new GroupSearchResult.NoServer());
			if (!(result instanceof GroupSearchResult.NoServer) || Thread.currentThread().isInterrupted()) {
				return result;
			}
		}
		return new GroupSearchResult.NoServer();
	}

	/**
	 * The wait of the guard at the next server URL: the wait of that server URL, or the rest of the total wait when it
	 * is shorter. The rest is the total wait less the time since the start of the call, so that no sum can overflow.
	 *
	 * @param serverWait the longest wait of the requests at 1 server URL
	 * @param totalWait  the longest wait of the whole call
	 * @param start      the value of {@link System#nanoTime()} at the start of the call
	 * @return the wait in nanoseconds; 0 or less when the total wait has ended
	 */
	private static long waitAtNextServer(Duration serverWait, Duration totalWait, long start) {
		long rest = totalWait.toNanos() - (System.nanoTime() - start);
		return Math.min(serverWait.toNanos(), rest);
	}

	/**
	 * The requests at 1 server URL on a thread of the thread source, with the guard: after the wait the caller stops
	 * the wait and interrupts the requests.
	 *
	 * @param waitNanos the wait in nanoseconds
	 * @param noAnswer  the result when the server gave no LDAP answer within the wait, or when the calling thread is
	 *                  interrupted during the wait; its interrupt flag then stays set
	 * @return the result of the requests
	 * @throws IllegalStateException when the requests end with an error that is not an error of the provider; the
	 *                               message names only the type of that error
	 */
	private <R> R guarded(Callable<R> requests, long waitNanos, R noAnswer) {
		FutureTask<R> task = new FutureTask<>(requests);
		threads.newThread(task).start();
		try {
			return task.get(waitNanos, TimeUnit.NANOSECONDS);
		}
		catch (TimeoutException ex) {
			return noAnswer;
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			return noAnswer;
		}
		catch (ExecutionException ex) {
			throw new IllegalStateException(
					"The LDAP request ended with an unexpected " + ex.getCause().getClass().getName() + ".");
		}
		finally {
			task.cancel(true);
		}
	}

	/** 1 bind at 1 server URL, on a new connection that the bind closes again. */
	private static BindResult bindOnce(String serverUrl, Duration timeout, String bindDn, byte[] password) {
		DirContext context;
		try {
			context = new InitialDirContext(environment(serverUrl, timeout, bindDn, password));
		}
		catch (NamingException ex) {
			return isAnswerOfTheServer(ex) ? new BindResult.Refused() : new BindResult.NoServer();
		}
		close(context);
		return new BindResult.Bound();
	}

	/**
	 * 1 bind with the bind DN and 1 search at 1 server URL, on a new connection that the search closes again.
	 *
	 * @param base   the search base as a DN; the search only reads it
	 * @param filter the user search filter with the encoded username in place of {@code {0}}
	 */
	private static SearchResult searchOnce(String serverUrl, Duration timeout, String bindDn, byte[] bindPassword,
			LdapName base, AccountSearch search, String filter) {
		DirContext context;
		try {
			context = new InitialDirContext(environment(serverUrl, timeout, bindDn, bindPassword));
		}
		catch (NamingException ex) {
			return isAnswerOfTheServer(ex) ? new SearchResult.Refused() : new SearchResult.NoServer();
		}
		try {
			return accountOf(context, base, search, filter);
		}
		catch (SizeLimitExceededException ex) {
			return new SearchResult.NoAccount();
		}
		catch (InvalidSearchFilterException | InvalidNameException ex) {
			// The provider parses the filter before it sends the search, and the search base is a DN already, so only
			// a server that does not accept the base gives a name error: the LDAP configuration is at fault. The
			// provider puts the base before the result code in that error, so the message does not start with the code.
			return new SearchResult.Refused();
		}
		catch (NamingException ex) {
			return isAnswerOfTheServer(ex) ? new SearchResult.Refused() : new SearchResult.NoServer();
		}
		finally {
			close(context);
		}
	}

	/**
	 * 1 bind with the bind DN and 1 group search at 1 server URL, on a new connection that the search closes again.
	 *
	 * @param base   the group search base as a DN; the search only reads it
	 * @param filter the group search filter with the encoded DN of the LDAP account in place of {@code {0}}
	 */
	private static GroupSearchResult groupsOnce(String serverUrl, Duration timeout, String bindDn,
			byte[] bindPassword, LdapName base, String filter) {
		DirContext context;
		try {
			context = new InitialDirContext(environment(serverUrl, timeout, bindDn, bindPassword));
		}
		catch (NamingException ex) {
			return isAnswerOfTheServer(ex) ? new GroupSearchResult.Refused() : new GroupSearchResult.NoServer();
		}
		try {
			return new GroupSearchResult.Groups(groupDnsOf(context, base, filter));
		}
		catch (SizeLimitExceededException | InvalidSearchFilterException | InvalidNameException ex) {
			// A server that stops the search at its limit gives only some groups, and the roles of some groups are not
			// the roles of the person. A filter that the provider cannot parse, and a base that the server does not
			// accept as a DN, are faults of the LDAP configuration.
			return new GroupSearchResult.Refused();
		}
		catch (NamingException ex) {
			return isAnswerOfTheServer(ex) ? new GroupSearchResult.Refused() : new GroupSearchResult.NoServer();
		}
		finally {
			close(context);
		}
	}

	/**
	 * The DN of each entry that the group search finds on a bound connection. The search asks for no attribute.
	 *
	 * @throws SizeLimitExceededException   when the server stops the search at its limit of entries
	 * @throws InvalidSearchFilterException when the provider cannot parse the group search filter
	 * @throws NamingException              when the server answers the search with an error, or gives no answer
	 */
	private static List<String> groupDnsOf(DirContext context, LdapName base, String filter) throws NamingException {
		SearchControls controls = new SearchControls();
		controls.setSearchScope(SearchControls.SUBTREE_SCOPE);
		controls.setReturningAttributes(new String[0]);
		List<String> dns = new ArrayList<>();
		NamingEnumeration<javax.naming.directory.SearchResult> results = context.search(base, filter, controls);
		try {
			while (results.hasMore()) {
				dns.add(results.next().getNameInNamespace());
			}
		}
		catch (PartialResultException ex) {
			throwWhenTheSearchFailed(ex);
		}
		finally {
			close(results);
		}
		return dns;
	}

	/**
	 * The LDAP account of the search on a bound connection. An LDAP account without a text in the username attribute
	 * is no LDAP account that a login can use, because a new OpenCelium user gets its username from it.
	 *
	 * @throws SizeLimitExceededException   when the server stops the search at the limit of the LDAP accounts
	 * @throws InvalidSearchFilterException when the provider cannot parse the user search filter
	 * @throws NamingException              when the server answers the search with an error, or gives no answer
	 */
	private static SearchResult accountOf(DirContext context, LdapName base, AccountSearch search, String filter)
			throws NamingException {
		SearchControls controls = new SearchControls();
		controls.setSearchScope(SearchControls.SUBTREE_SCOPE);
		controls.setCountLimit(MOST_MATCHES);
		controls.setReturningAttributes(new String[] { search.usernameAttribute(), search.emailAttribute() });
		List<javax.naming.directory.SearchResult> matches = new ArrayList<>();
		NamingEnumeration<javax.naming.directory.SearchResult> results = context.search(base, filter, controls);
		try {
			while (results.hasMore()) {
				matches.add(results.next());
			}
		}
		catch (PartialResultException ex) {
			throwWhenTheSearchFailed(ex);
		}
		finally {
			close(results);
		}
		if (matches.size() != 1) {
			return new SearchResult.NoAccount();
		}
		javax.naming.directory.SearchResult match = matches.getFirst();
		String username = textOf(match.getAttributes(), search.usernameAttribute());
		if (username == null) {
			return new SearchResult.NoAccount();
		}
		return new SearchResult.Found(new LdapAccount(match.getNameInNamespace(), username,
				textOf(match.getAttributes(), search.emailAttribute())));
	}

	/**
	 * Tells the 2 cases of a partial result apart. A referral as the answer to the search is an error result: the
	 * server did not do the search, and an empty result would hide a wrong search base. The same applies to the result
	 * code "partial results", the form of a referral in the old LDAP version 2. The references to other servers at the
	 * end of a successful search are no error, and the results before them stand: Microsoft Active Directory sends them
	 * in a search from the root of a domain. The client follows neither, so that the password goes only to the server
	 * URL of the request.
	 *
	 * @throws PartialResultException the given error, when a result code in the answer of the server made it
	 */
	private static void throwWhenTheSearchFailed(PartialResultException ex) throws PartialResultException {
		if (isAnswerOfTheServer(ex)) {
			throw ex;
		}
	}

	/**
	 * @return the first value of the attribute when it is a text that is not empty, else {@code null}: the LDAP account
	 *         has no such attribute, or its value is binary
	 */
	private static String textOf(Attributes attributes, String attributeId) throws NamingException {
		Attribute attribute = attributes.get(attributeId);
		if (attribute == null || attribute.size() == 0) {
			return null;
		}
		return attribute.get() instanceof String text && !text.isEmpty() ? text : null;
	}

	/** The environment of the provider for 1 connection with a simple bind. */
	private static Hashtable<String, Object> environment(String serverUrl, Duration timeout, String dn,
			byte[] password) {
		String timeoutMillis = Long.toString(timeout.toMillis());
		Hashtable<String, Object> environment = new Hashtable<>();
		environment.put(Context.INITIAL_CONTEXT_FACTORY, CONTEXT_FACTORY);
		environment.put(Context.PROVIDER_URL, serverUrl);
		environment.put(Context.SECURITY_AUTHENTICATION, "simple");
		environment.put(Context.SECURITY_PRINCIPAL, dn);
		environment.put(Context.SECURITY_CREDENTIALS, password);
		environment.put(Context.REFERRAL, "ignore");
		environment.put(CONNECTION_POOL, "false");
		environment.put(CONNECT_TIMEOUT, timeoutMillis);
		environment.put(READ_TIMEOUT, timeoutMillis);
		return environment;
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

	/** Closes the results of a search; the client read them already, so an error of the close changes no result. */
	private static void close(NamingEnumeration<?> results) {
		try {
			results.close();
		}
		catch (NamingException ex) {
			// The results are read, and the close of the connection follows.
		}
	}

}
