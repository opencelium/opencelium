package io.opencelium.core.variables.shared;

public sealed interface BodyResult {

	record Read(GlobalVariableBody body) implements BodyResult {

	}

	record Refused(GlobalVariableError error) implements BodyResult {

	}

}
