package io.opencelium.core.connector.variables;

import java.util.List;
import java.util.Map;
import java.util.Set;

import io.opencelium.core.connector.values.ValueError;

public sealed interface FillResult {

	record Filled(Map<String, String> publicValues, Set<String> globalVariables) implements FillResult {

	}

	record Refused(List<ValueError> errors) implements FillResult {

	}

}
