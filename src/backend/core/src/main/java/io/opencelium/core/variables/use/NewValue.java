package io.opencelium.core.variables.use;

import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/// `before` and `after` are the texts that a connector gets. `null` is a value that no connector can use as a text, and
/// each value of a secret global variable.
@NamedInterface(name = "connectors", propagate = false)
public record NewValue(String globalVariable, @Nullable String before, @Nullable String after,
		boolean acceptAddresses) {

	/// Without the name and the texts, which can be private: a log line can show the text of a record.
	@Override
	public String toString() {
		return "NewValue[acceptAddresses=" + acceptAddresses + "]";
	}

}
