package io.opencelium.startup.setup;

import java.util.Arrays;
import java.util.Optional;

public enum Subcommand {

	SETUP("setup");

	private final String word;

	Subcommand(String word) {
		this.word = word;
	}

	public String word() {
		return word;
	}

	static Optional<Subcommand> parse(String word) {
		return Arrays.stream(values()).filter(command -> command.word.equals(word)).findFirst();
	}

}
