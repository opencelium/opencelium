package io.opencelium.execution.reference;

/// Only `{#global.` starts a reference in a value of a connector. Each other text stays as it is, also `{##` and a
/// reference to a node. A value can be a credential, so no `toString()` shows a part of it.
public sealed interface ConnectorValuePart {

	static Iterable<ConnectorValuePart> readText(String text) {
		throw new UnsupportedOperationException();
	}

	record Text(String text) implements ConnectorValuePart {

	}

	record GlobalVariable(String name) implements ConnectorValuePart {

	}

	record Incorrect() implements ConnectorValuePart {

	}

}
