package io.opencelium.core.variables.connectors;

import java.util.Set;

import org.springframework.modulith.NamedInterface;

import io.opencelium.common.secret.SecretReference;

@NamedInterface(name = "connectors", propagate = false)
public sealed interface ConnectorGlobalVariable {

	@NamedInterface(name = "connectors", propagate = false)
	record Text(String text, String valueId) implements ConnectorGlobalVariable {

		/// Without the components: a value can be private, and a log line can show the text of a record.
		@Override
		public String toString() {
			return "Text[]";
		}

	}

	@NamedInterface(name = "connectors", propagate = false)
	record Secret(SecretReference secret, Set<String> addresses, String valueId) implements ConnectorGlobalVariable {

		public Secret(String valueId) {
			this(null, Set.of(), valueId);
		}

		/// Without the components: a log line can show the text of a record.
		@Override
		public String toString() {
			return "Secret[]";
		}

	}

	/// The caller had no more memory for the text of a global variable that the connector can use.
	@NamedInterface(name = "connectors", propagate = false)
	record AboveLimit() implements ConnectorGlobalVariable {

	}

	/// 1 answer without a reason: the error of a connector must not show that a global variable without access exists.
	@NamedInterface(name = "connectors", propagate = false)
	record NotUsable() implements ConnectorGlobalVariable {

	}

}
