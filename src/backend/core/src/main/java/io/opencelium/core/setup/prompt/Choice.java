package io.opencelium.core.setup.prompt;

import java.util.Objects;

public record Choice(String label, String summary, String help) {

	public Choice {
		Objects.requireNonNull(label, "label");
		Objects.requireNonNull(summary, "summary");
		Objects.requireNonNull(help, "help");
	}

}
