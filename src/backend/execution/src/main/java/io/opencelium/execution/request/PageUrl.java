package io.opencelium.execution.request;

import java.net.URI;
import java.util.Map;
import java.util.Optional;

/**
 * The external system decides this URL, and the request has the credentials of the connector. So {@link #of} accepts
 * only the address of the request that gave the page. No record and no {@code toString()}: the URL can hold a
 * credential.
 */
public final class PageUrl {

	private static final String SCHEME_END = "://";

	private static final String AUTHORITY_START = "//";

	private static final String FRAGMENT_START = "#";

	private static final String QUERY_START = "?";

	private static final String SLASH = "/";

	private static final String SAME_LEVEL = ".";

	private static final String LEVEL_ABOVE = "..";

	private final String beforeThePath;

	private final String pathAndQuery;

	private PageUrl(String beforeThePath, String pathAndQuery) {
		this.beforeThePath = beforeThePath;
		this.pathAndQuery = pathAndQuery;
	}

	public static Optional<PageUrl> of(String url, URI request) {
		String resolved = resolved(upTo(FRAGMENT_START, url), request);
		int endOfHost = RequestNodeAddress.endOfHost(resolved);
		if (endOfHost < 0) {
			return Optional.empty();
		}
		String beforeThePath = resolved.substring(0, endOfHost);
		Optional<RequestAddress> expected = RequestAddress.ofPlainUrl(request.toString());
		return RequestNodeUrl.of(beforeThePath, "")
			.filter(start -> !start.hasUserInformation() && expected.equals(Optional.of(start.address())))
			.map(_ -> new PageUrl(beforeThePath, withoutDotSegments(resolved.substring(endOfHost), false)));
	}

	public static boolean hasAddress(String url) {
		return url.startsWith(AUTHORITY_START) || hasScheme(url);
	}

	/**
	 * Gives 1 text that has the effect of {@code earlier} and then of {@code next}, 2 texts without an address. The
	 * page of {@code request} gave {@code next}. The dot at the start of the result is necessary: the path after it
	 * can start with a slash or with a part that looks like a scheme.
	 */
	public static String joined(String earlier, String next, URI request) {
		String text = upTo(FRAGMENT_START, next);
		if (text.startsWith(SLASH)) {
			return text;
		}
		String path = upTo(QUERY_START, upTo(FRAGMENT_START, earlier));
		if (text.startsWith(QUERY_START)) {
			return path + text;
		}
		String afterTheRequest = folderOf(request.getRawPath()) + text;
		if (isAboveTheRoot(afterTheRequest)) {
			// No part of the request stays in this path. With its levels, the text would grow with each such page.
			return SLASH + SAME_LEVEL + withoutDotSegments(afterTheRequest, false);
		}
		boolean fromTheRoot = path.startsWith(SLASH);
		String folder = folderOf(withoutDotSegments(fromTheRoot ? path : SLASH + path, !fromTheRoot));
		return (fromTheRoot ? SLASH : "") + SAME_LEVEL + withoutDotSegments(folder + text, !fromTheRoot);
	}

	private static boolean isAboveTheRoot(String path) {
		return withoutDotSegments(path, true).startsWith(SLASH + LEVEL_ABOVE + SLASH);
	}

	/**
	 * The encoding can make a text 9 times as long. With {@code maxCharacters} above a ninth of
	 * {@link RequestLimits#MAX_CHARACTERS}, it can throw an {@link ItemLimitException} in place of an empty result.
	 */
	public Optional<URI> encoded(int maxCharacters) {
		if (pathAndQuery.length() > maxCharacters) {
			return Optional.empty();
		}
		return RequestNodeUrl.of(beforeThePath + pathAndQuery, "")
			.map(url -> url.with(Map.of(), ""))
			.filter(url -> url.toString().length() - beforeThePath.length() <= maxCharacters);
	}

	/** Not {@link URI#resolve}: for a URL that has only a query, it removes the last part of the path. */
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
		return address + folderOf(path) + url;
	}

	private static String folderOf(String path) {
		return path.isEmpty() ? SLASH : path.substring(0, path.lastIndexOf(SLASH) + 1);
	}

	private static String upTo(String end, String url) {
		int index = url.indexOf(end);
		return index < 0 ? url : url.substring(0, index);
	}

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

	/** Without {@code keepsLevelsAbove}, a {@code ..} above the start of the path has no effect. */
	private static String withoutDotSegments(String pathAndQuery, boolean keepsLevelsAbove) {
		int queryStart = pathAndQuery.indexOf(QUERY_START);
		int pathEnd = queryStart < 0 ? pathAndQuery.length() : queryStart;
		StringBuilder path = new StringBuilder();
		int endOfTheLevels = 0;
		int slash = 0;
		while (slash < pathEnd) {
			int next = pathAndQuery.indexOf(SLASH, slash + 1);
			int end = next < 0 || next > pathEnd ? pathEnd : next;
			String part = pathAndQuery.substring(slash + 1, end);
			boolean above = LEVEL_ABOVE.equals(part);
			if (above && path.length() > endOfTheLevels) {
				path.setLength(path.lastIndexOf(SLASH));
			}
			else if (above && keepsLevelsAbove) {
				path.append(SLASH).append(part);
				endOfTheLevels = path.length();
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
