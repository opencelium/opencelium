package io.opencelium.startup.setup.values;

import java.util.Objects;
import java.util.Optional;

/// The names of the application in the texts of the setup. The version is empty when the application does not run from
/// its jar.
public record SetupNames(String product, String jar, Optional<String> version) {

	public SetupNames {
		Objects.requireNonNull(product, "product");
		Objects.requireNonNull(jar, "jar");
		Objects.requireNonNull(version, "version");
	}

	public String setupCommand() {
		return "java -jar " + jar + " setup";
	}

	String templateHint() {
		return "A template with every key: " + setupCommand() + " --template";
	}

}
