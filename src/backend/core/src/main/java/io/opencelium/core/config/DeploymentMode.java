package io.opencelium.core.config;

import java.util.Arrays;
import java.util.Locale;
import java.util.Optional;
import java.util.stream.Collectors;

public enum DeploymentMode {

	SELF_HOST("self-host", true, true),

	CLOUD("cloud", false, false);

	public static final DeploymentMode DEFAULT = SELF_HOST;

	private final String propertyValue;

	private final boolean mongoUriHasDefault;

	private final boolean generatesMasterKey;

	DeploymentMode(String propertyValue, boolean mongoUriHasDefault, boolean generatesMasterKey) {
		this.propertyValue = propertyValue;
		this.mongoUriHasDefault = mongoUriHasDefault;
		this.generatesMasterKey = generatesMasterKey;
	}

	public String propertyValue() {
		return propertyValue;
	}

	public boolean mongoUriHasDefault() {
		return mongoUriHasDefault;
	}

	public boolean generatesMasterKey() {
		return generatesMasterKey;
	}

	public static Optional<DeploymentMode> parse(String value) {
		if (value == null) {
			return Optional.empty();
		}
		String normalized = value.strip().toLowerCase(Locale.ROOT).replace('_', '-');
		return Arrays.stream(values()).filter(mode -> mode.propertyValue.equals(normalized)).findFirst();
	}

	static String allowedValues() {
		return Arrays.stream(values()).map(DeploymentMode::propertyValue).collect(Collectors.joining(", "));
	}

}
