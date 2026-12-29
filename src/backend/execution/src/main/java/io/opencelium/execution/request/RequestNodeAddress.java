package io.opencelium.execution.request;

import java.nio.charset.StandardCharsets;
import java.util.BitSet;
import java.util.Optional;

import io.opencelium.common.invoker.PlaceholderText;
import io.opencelium.execution.reference.WorkflowReference;

public final class RequestNodeAddress {

	private static final String SCHEME_END = "://";

	private static final String HOST_ENDS = "/?#";

	private RequestNodeAddress() {
	}

	/**
	 * The value of a reference in the user information can still change the host, so this address alone does not permit
	 * a run to send a secret.
	 */
	public static Optional<RequestAddress> of(String url) {
		String withoutValues = withoutReferences(url);
		int endOfHost = endOfHost(withoutValues);
		if (endOfHost < 0) {
			return Optional.empty();
		}
		return ofPlainText(PlaceholderText.withoutEscapes(withoutValues.substring(0, endOfHost)));
	}

	static Optional<RequestAddress> ofPlainText(String beforeThePath) {
		// java.net.URI permits a character outside ASCII in the user information. Another reader can change it into an
		// ASCII character, for example a wide slash into the slash that ends the host.
		return StandardCharsets.US_ASCII.newEncoder().canEncode(beforeThePath)
				? RequestAddress.ofPlainUrl(beforeThePath) : Optional.empty();
	}

	private static String withoutReferences(String url) {
		// A character in a reference divides no URL, for example the slash in {#webhook.body.$['a/b']}.
		BitSet references = WorkflowReference.positionsIn(url);
		StringBuilder text = new StringBuilder(url.length());
		int from = 0;
		int start = references.nextSetBit(from);
		while (start >= 0) {
			text.append(url, from, start).append(RequestAddress.HIDDEN_VALUE);
			from = references.nextClearBit(start);
			start = references.nextSetBit(from);
		}
		return text.append(url, from, url.length()).toString();
	}

	static int endOfHost(String url) {
		int endOfScheme = url.indexOf(SCHEME_END);
		if (endOfScheme < 0) {
			return -1;
		}
		int i = endOfScheme + SCHEME_END.length();
		while (i < url.length() && HOST_ENDS.indexOf(url.charAt(i)) < 0) {
			i++;
		}
		return i;
	}

}
