package io.opencelium.core.variables.shared;

import java.util.Optional;

import org.jspecify.annotations.Nullable;

import io.opencelium.execution.node.ValueText;

/// The fill of a connector and the comparison of an old and a new value must both use this text: with a second rule,
/// core could accept an address that no request has.
public final class ConnectorText {

	private ConnectorText() {
	}

	/// Empty for a value that no connector can use.
	public static Optional<String> of(@Nullable Object value) {
		return ValueText.ofSingleValue(value).filter(text -> !text.isEmpty());
	}

}
