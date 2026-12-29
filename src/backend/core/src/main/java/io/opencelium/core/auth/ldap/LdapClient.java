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
 * No exception of the LDAP provider and no text of one leaves this class: it can hold a DN, the address of a server or
 * a text of the server.
 */
final class LdapClient {

	private static final String CONTEXT_FACTORY = "com.sun.jndi.ldap.LdapCtxFactory";

	/** The provider also uses it for the answer to the bind. */
	private static final String CONNECT_TIMEOUT = "com.sun.jndi.ldap.connect.timeout";

	private static final String READ_TIMEOUT = "com.sun.jndi.ldap.read.timeout";

	/** The pool of the provider would keep the password for a later bind. */
	private static final String CONNECTION_POOL = "com.sun.jndi.ldap.connect.pool";

	/**
	 * The type of an exception does not tell an answer of a server from no answer: the provider gives the same type for
	 * the result code "protocol error" as for a connection that ended without an answer.
	 */
	private static final String RESULT_CODE_MESSAGE = "[LDAP: error code ";

	/** 2 are enough to tell 1 LDAP account from more than 1. */
	private static final long MOST_MATCHES = 2;

	/** The bind with the bind DN and then the search, each with its own timeout. */
	private static final int REQUESTS_OF_A_SEARCH = 2;

	private static final Duration NO_TOTAL_WAIT = Duration.ofNanos(Long.MAX_VALUE);

	private final ThreadFactory threads;

	/**
	 * The threads must be virtual: an interrupt closes the socket of a virtual thread at once, so a request that is not
	 * connected at its timeout never sends the password. It does not end the socket I/O of a platform thread.
	 */
	LdapClient(ThreadFactory threads) {
		this.threads = threads;
	}

	BindResult bind(List<String> serverUrls, Duration timeout, String bindDn, byte[] password) {
		return bind(serverUrls, timeout, NO_TOTAL_WAIT, bindDn, password);
	}

	BindResult bind(List<String> serverUrls, Duration timeout, Duration totalWait, String bindDn, byte[] password) {
		long start = System.nanoTime();
		// A bind with an empty password is an unauthenticated bind, which many LDAP servers accept.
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

	SearchResult search(List<String> serverUrls, Duration timeout, String bindDn, byte[] bindPassword,
			AccountSearch search, String username) {
		return search(serverUrls, timeout, NO_TOTAL_WAIT, bindDn, bindPassword, search, username);
	}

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
		// Encoded, so that the name of a login stays a value and cannot change the filter.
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

	/** Calculates the rest and not the end time: the sum of the start and {@link #NO_TOTAL_WAIT} would overflow. */
	private static long waitAtNextServer(Duration serverWait, Duration totalWait, long start) {
		long rest = totalWait.toNanos() - (System.nanoTime() - start);
		return Math.min(serverWait.toNanos(), rest);
	}

	/**
	 * The timeouts of the provider limit each step and not the whole request, so a server that sends its answer slowly
	 * could hold a request for a long time.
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
			// A name error is an answer of the server too, but the provider puts the search base before the result code
			// in its message, so isAnswerOfTheServer does not see it.
			return new SearchResult.Refused();
		}
		catch (NamingException ex) {
			return isAnswerOfTheServer(ex) ? new SearchResult.Refused() : new SearchResult.NoServer();
		}
		finally {
			close(context);
		}
	}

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
			// the roles of the person.
			return new GroupSearchResult.Refused();
		}
		catch (NamingException ex) {
			return isAnswerOfTheServer(ex) ? new GroupSearchResult.Refused() : new GroupSearchResult.NoServer();
		}
		finally {
			close(context);
		}
	}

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
	 * A referral as the answer is an error: an empty result would hide a wrong search base. References after the
	 * results are no error: Microsoft Active Directory sends them in a search from the root of a domain.
	 */
	private static void throwWhenTheSearchFailed(PartialResultException ex) throws PartialResultException {
		if (isAnswerOfTheServer(ex)) {
			throw ex;
		}
	}

	private static String textOf(Attributes attributes, String attributeId) throws NamingException {
		Attribute attribute = attributes.get(attributeId);
		if (attribute == null || attribute.size() == 0) {
			return null;
		}
		return attribute.get() instanceof String text && !text.isEmpty() ? text : null;
	}

	private static Hashtable<String, Object> environment(String serverUrl, Duration timeout, String dn,
			byte[] password) {
		String timeoutMillis = Long.toString(timeout.toMillis());
		Hashtable<String, Object> environment = new Hashtable<>();
		environment.put(Context.INITIAL_CONTEXT_FACTORY, CONTEXT_FACTORY);
		environment.put(Context.PROVIDER_URL, serverUrl);
		environment.put(Context.SECURITY_AUTHENTICATION, "simple");
		environment.put(Context.SECURITY_PRINCIPAL, dn);
		// As bytes, which the caller zeroes: a text would stay in memory.
		environment.put(Context.SECURITY_CREDENTIALS, password);
		// The password goes only to this server: with "follow", the provider also binds with it at the server that a
		// referral names.
		environment.put(Context.REFERRAL, "ignore");
		environment.put(CONNECTION_POOL, "false");
		environment.put(CONNECT_TIMEOUT, timeoutMillis);
		environment.put(READ_TIMEOUT, timeoutMillis);
		return environment;
	}

	private static boolean isAnswerOfTheServer(NamingException ex) {
		return ex.getExplanation() != null && ex.getExplanation().startsWith(RESULT_CODE_MESSAGE);
	}

	/** The result is known before the close, so an error of the close must not change it. */
	private static void close(DirContext context) {
		try {
			context.close();
		}
		catch (NamingException ex) {
		}
	}

	private static void close(NamingEnumeration<?> results) {
		try {
			results.close();
		}
		catch (NamingException ex) {
		}
	}

}
