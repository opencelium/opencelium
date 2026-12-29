package io.opencelium.core.setup.values;

import java.util.Arrays;
import java.util.Optional;
import java.util.stream.Collectors;

import io.opencelium.core.config.BootstrapProperties;
import io.opencelium.core.config.OpenCeliumProperties;

public enum ValueKey {

	DATA_DIR("data-dir", OpenCeliumProperties.DATA_DIR),

	PORT("port", BootstrapProperties.SERVER_PORT),

	MONGO("mongo"),

	MONGO_URI("mongo-uri"),

	MASTER_KEY("master-key"),

	ADMIN_USERNAME("admin-username");

	private final String word;

	private final String property;

	ValueKey(String word) {
		this(word, null);
	}

	ValueKey(String word, String property) {
		this.word = word;
		this.property = property;
	}

	public String word() {
		return word;
	}

	/** Empty also when more than 1 property gives the value: the step then reads the environment itself. */
	public Optional<String> property() {
		return Optional.ofNullable(property);
	}

	public static Optional<ValueKey> parse(String word) {
		return Arrays.stream(values()).filter(key -> key.word.equals(word)).findFirst();
	}

	public static String words() {
		return Arrays.stream(values()).map(ValueKey::word).collect(Collectors.joining(", "));
	}

}
