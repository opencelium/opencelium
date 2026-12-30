package io.opencelium.execution.paging;

import java.net.URI;
import java.util.Optional;

import org.jspecify.annotations.Nullable;

import io.opencelium.execution.request.PageUrl;

/// The next URLs of a list as the external system wrote them, in 2 texts for all pages. A finished URL can hold a
/// protected value of the node, so the object keeps none.
final class NextUrlTexts {

	/// The last text with an address, or else the first text. No later text is joined with it: the URL of the node can
	/// end with `..`, but the URL that this text gives cannot.
	private @Nullable String start;

	private @Nullable String joined;

	void add(String next, URI request) {
		if (start == null || PageUrl.hasAddress(next)) {
			start = next;
			joined = null;
		}
		else {
			joined = joined == null ? next : PageUrl.joined(joined, next, request);
		}
	}

	Optional<URI> resolvedAgainst(URI first) {
		return resolved(joined, resolved(start, Optional.of(first)));
	}

	private static Optional<URI> resolved(@Nullable String text, Optional<URI> request) {
		return text == null ? request
				: request.flatMap(url -> PageUrl.of(text, url))
					.flatMap(found -> found.encoded(PageSequence.MAX_CHARACTERS));
	}

}
