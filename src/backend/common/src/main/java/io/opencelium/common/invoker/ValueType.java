package io.opencelium.common.invoker;

import java.util.Locale;
import java.util.Optional;

public enum ValueType {

	STRING,

	INTEGER,

	NUMBER,

	BOOLEAN,

	OBJECT,

	ARRAY;

	public static Optional<ValueType> of(String typeName) {
		for (ValueType type : values()) {
			if (type.typeName().equals(typeName)) {
				return Optional.of(type);
			}
		}
		return Optional.empty();
	}

	/** The invoker files and the stored invokers have this text, so a constant must keep its name. */
	public String typeName() {
		return name().toLowerCase(Locale.ROOT);
	}

}
