package io.opencelium.startup.setup;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

public record LaunchDecision(Kind kind, String reason, boolean batch, Optional<Path> setupFile,
		List<String> springArguments) {

	public enum Kind {

		HELP,

		TEMPLATE,

		BOOT,

		WIZARD

	}

	public LaunchDecision {
		Objects.requireNonNull(kind, "kind");
		Objects.requireNonNull(reason, "reason");
		Objects.requireNonNull(setupFile, "setupFile");
		springArguments = List.copyOf(springArguments);
	}

	/** Without the arguments of Spring Boot: one of them can be a password. */
	@Override
	public String toString() {
		return "LaunchDecision[kind=" + kind + ", reason=" + reason + ", batch=" + batch + ", setupFile=" + setupFile
				+ ", springArguments=" + springArguments.size() + "]";
	}

}
