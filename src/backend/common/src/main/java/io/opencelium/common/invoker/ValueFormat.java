package io.opencelium.common.invoker;

import java.util.Optional;

/**
 * The format of a value in an invoker file: it makes a type more exact. The formats come from OpenAPI 3.0 and JSON
 * Schema 2020-12, for the same types, without {@code password}. Each format belongs to 1 type. Only {@link #INT32} and
 * {@link #INT64} limit a value, to the range of a 32-bit or a 64-bit integer; the other formats tell a reader what the
 * value means.
 */
public enum ValueFormat {

	INT32("int32", ValueType.INTEGER),

	INT64("int64", ValueType.INTEGER),

	FLOAT("float", ValueType.NUMBER),

	DOUBLE("double", ValueType.NUMBER),

	BYTE("byte", ValueType.STRING),

	BINARY("binary", ValueType.STRING),

	DATE("date", ValueType.STRING),

	DATE_TIME("date-time", ValueType.STRING),

	TIME("time", ValueType.STRING),

	DURATION("duration", ValueType.STRING),

	EMAIL("email", ValueType.STRING),

	IDN_EMAIL("idn-email", ValueType.STRING),

	HOSTNAME("hostname", ValueType.STRING),

	IDN_HOSTNAME("idn-hostname", ValueType.STRING),

	IPV4("ipv4", ValueType.STRING),

	IPV6("ipv6", ValueType.STRING),

	URI("uri", ValueType.STRING),

	URI_REFERENCE("uri-reference", ValueType.STRING),

	IRI("iri", ValueType.STRING),

	IRI_REFERENCE("iri-reference", ValueType.STRING),

	UUID("uuid", ValueType.STRING),

	URI_TEMPLATE("uri-template", ValueType.STRING),

	JSON_POINTER("json-pointer", ValueType.STRING),

	RELATIVE_JSON_POINTER("relative-json-pointer", ValueType.STRING),

	REGEX("regex", ValueType.STRING);

	private final String formatName;

	private final ValueType type;

	ValueFormat(String formatName, ValueType type) {
		this.formatName = formatName;
		this.type = type;
	}

	/**
	 * @param formatName the name of a format in an invoker file, for example {@code date-time}
	 * @return the format with the name; empty when the format has no such name
	 */
	public static Optional<ValueFormat> of(String formatName) {
		for (ValueFormat format : values()) {
			if (format.formatName.equals(formatName)) {
				return Optional.of(format);
			}
		}
		return Optional.empty();
	}

	/** @return the name of the format in the invoker file and in the JSON form, for example {@code date-time} */
	public String formatName() {
		return formatName;
	}

	/** @return the type that the format makes more exact */
	public ValueType type() {
		return type;
	}

}
