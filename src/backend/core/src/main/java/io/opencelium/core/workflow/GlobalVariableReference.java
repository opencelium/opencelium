package io.opencelium.core.workflow;

import java.util.Objects;

public record GlobalVariableReference(String name, String alias, String path) {

	public GlobalVariableReference {
		Objects.requireNonNull(name, "name");
		Objects.requireNonNull(alias, "alias");
		Objects.requireNonNull(path, "path");
	}

}
