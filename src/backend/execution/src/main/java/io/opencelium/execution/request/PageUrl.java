package io.opencelium.execution.request;

import java.net.URI;
import java.util.Map;
import java.util.Optional;

/**
 * The URL that a page of a list gives for the request of the next page. The external system decides this URL, and the
 * request has the credentials of the connector. So the URL is accepted only with the address of the request that gave the
 * page.
 * <p>
 * A relative URL is resolved as RFC 3986 tells. {@link URI#resolve} follows an older standard: it removes the last part
 * of the path for a URL that has only a query. The address is examined in the full URL that goes out, after this step.
 * {@link RequestNodeUrl} has the other rules: which character is permitted before the path, and which one is encoded after
 * it. No part of the URL is a placeholder or a {@code :name} part.
 * <p>
 * The object has no text form of its own, because a URL can hold a credential.
 */
public final class PageUrl {

	private static final String SCHEME_END = "://";

	private static final String AUTHORITY_START = "//";

	private static final String FRAGMENT_START = "#";

	private static final String QUERY_START = "?";

	private static final String SLASH = "/";

	private static final String SAME_LEVEL = ".";

	private static final String LEVEL_ABOVE = "..";

	/** The scheme, the host and the port. */
	private final String beforeThePath;

	/** The path and the query, which are not encoded. */
	private final String pathAndQuery;

	private PageUrl(String beforeThePath, String pathAndQuery) {
		this.beforeThePath = beforeThePath;
		this.pathAndQuery = pathAndQuery;
	}

	/**
	 * @param url     the URL as the page gives it, also a relative one. Its fragment is no part of a request.
	 * @param request the URL of the request that gave the page
	 * @return the resolved URL, not encoded; empty when it has another address than the request, no address, or a username
	 *         or a password
	 */
	public static Optional<PageUrl> of(String url, URI request) {
		int fragment = url.indexOf(FRAGMENT_START);
		String resolved = resolved(fragment < 0 ? url : url.substring(0, fragment), request);
		int endOfHost = RequestNodeAddress.endOfHost(resolved);
		if (endOfHost < 0) {
			return Optional.empty();
		}
		String beforeThePath = resolved.substring(0, endOfHost);
		Optional<RequestAddress> expected = RequestAddress.ofPlainUrl(request.toString());
		return RequestNodeUrl.of(beforeThePath, "")
			.filter(start -> !start.hasUserInformation() && expected.equals(Optional.of(start.address())))
			.map(_ -> new PageUrl(beforeThePath, withoutDotSegments(resolved.substring(endOfHost))));
	}

	/**
	 * @param maxCharacters the most characters that the encoded path and query can have together. The encoding can make a
	 *                      text 9 times as long, so the limit is less than a ninth of
	 *                      {@value RequestLimits#MAX_CHARACTERS}, the limit for the URL of a node.
	 * @return the full URL of the request of the next page; empty when its path and query are above the limit
	 */
	public Optional<URI> encoded(int maxCharacters) {
		// The encoding makes no text shorter, so a text above the limit needs no encoding.
		if (pathAndQuery.length() > maxCharacters) {
			return Optional.empty();
		}
		return RequestNodeUrl.of(beforeThePath + pathAndQuery, "")
			.map(url -> url.with(Map.of(), ""))
			.filter(url -> url.toString().length() - beforeThePath.length() <= maxCharacters);
	}

	/** @param url a URL without a fragment */
	private static String resolved(String url, URI request) {
		if (hasScheme(url)) {
			return url;
		}
		if (url.startsWith(AUTHORITY_START)) {
			return request.getScheme() + ":" + url;
		}
		String address = request.getScheme() + SCHEME_END + request.getRawAuthority();
		if (url.startsWith(SLASH)) {
			return address + url;
		}
		String path = request.getRawPath();
		if (url.isEmpty()) {
			return address + path + (request.getRawQuery() == null ? "" : QUERY_START + request.getRawQuery());
		}
		if (url.startsWith(QUERY_START)) {
			return address + path + url;
		}
		return address + (path.isEmpty() ? SLASH : path.substring(0, path.lastIndexOf(SLASH) + 1)) + url;
	}

	/** A colon after another character, for example after a slash, is a part of a relative URL. */
	private static boolean hasScheme(String url) {
		int i = 0;
		while (i < url.length() && isPartOfAScheme(url.charAt(i), i)) {
			i++;
		}
		return i > 0 && i < url.length() && url.charAt(i) == ':';
	}

	private static boolean isPartOfAScheme(char character, int index) {
		return character >= 'a' && character <= 'z' || character >= 'A' && character <= 'Z'
				|| index > 0 && (character >= '0' && character <= '9' || "+-.".indexOf(character) >= 0);
	}

	/**
	 * Removes each part {@code .} of the path, and each part {@code ..} together with the part before it. A part {@code ..}
	 * at the start of the path has no part before it, so it cannot go above the host.
	 *
	 * @param pathAndQuery a path that is empty or starts with a slash, and the query after it
	 */
	private static String withoutDotSegments(String pathAndQuery) {
		int queryStart = pathAndQuery.indexOf(QUERY_START);
		int pathEnd = queryStart < 0 ? pathAndQuery.length() : queryStart;
		StringBuilder path = new StringBuilder();
		int slash = 0;
		while (slash < pathEnd) {
			int next = pathAndQuery.indexOf(SLASH, slash + 1);
			int end = next < 0 || next > pathEnd ? pathEnd : next;
			String part = pathAndQuery.substring(slash + 1, end);
			boolean above = LEVEL_ABOVE.equals(part);
			if (above) {
				path.setLength(Math.max(path.lastIndexOf(SLASH), 0));
			}
			if (!above && !SAME_LEVEL.equals(part)) {
				path.append(SLASH).append(part);
			}
			else if (end == pathEnd) {
				path.append(SLASH);
			}
			slash = end;
		}
		return path + pathAndQuery.substring(pathEnd);
	}

}
