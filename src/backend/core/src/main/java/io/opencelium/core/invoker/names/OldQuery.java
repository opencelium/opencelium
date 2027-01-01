package io.opencelium.core.invoker.names;

import java.util.List;

/// The query of a URL in the files of OpenCelium 5. An old invoker file and an old template file must give the same
/// name for 1 parameter: else a paging writes its value into another parameter.
public final class OldQuery {

	private OldQuery() {
	}

	/// `query` is the text after the question mark. A name can occur more than 1 time.
	public static List<Pair> pairsOf(String query) {
		throw new UnsupportedOperationException();
	}

	/// `oldValue` is the value as the URL has it, without a decoding: only it shows if a brace was encoded. The 2 values
	/// are empty for a pair without an equals sign.
	public record Pair(String name, String value, String oldValue) {

	}

}
