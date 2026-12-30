package io.opencelium.core.connector.variables;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import io.opencelium.core.connector.values.ValueError;
import io.opencelium.core.variables.connectors.ConnectorGlobalVariable;

public sealed interface FillResult {

	/// `publicValues` has the values of the global variables, which can be private: no document, response or log line
	/// may get them. `secrets` has the secret global variable of each protected item with a reference.
	record Filled(Map<String, String> publicValues, Map<String, ConnectorGlobalVariable.Secret> secrets)
			implements FillResult {

		public Filled {
			// Not Map.copyOf: it is very slow with many item names of 1 hash code, which an OpenCelium user can choose.
			publicValues = Collections.unmodifiableMap(new LinkedHashMap<>(publicValues));
			secrets = Collections.unmodifiableMap(new LinkedHashMap<>(secrets));
		}

		/// `connection` must have the fields as they are after the request, also the ones that the request keeps.
		public List<ValueError> protectionErrors(ConnectionFields connection) {
			return secrets.entrySet()
				.stream()
				.flatMap(secret -> ProtectionRules.brokenBy(connection, secret.getValue())
					.stream()
					.map(rule -> new ValueError(secret.getKey(), rule.problem())))
				.toList();
		}

		/// Only the counts: a log line can show the text of a record.
		@Override
		public String toString() {
			return "Filled[publicValues=" + publicValues.size() + ", secrets=" + secrets.size() + "]";
		}

	}

	record Refused(List<ValueError> errors) implements FillResult {

		public Refused {
			errors = List.copyOf(errors);
		}

	}

}
