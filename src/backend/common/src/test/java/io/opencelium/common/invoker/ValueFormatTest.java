package io.opencelium.common.invoker;

import java.util.Optional;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * A format has its name in the invoker file and the type that it makes more exact. The formats are the formats of
 * OpenAPI 3.0 and JSON Schema 2020-12 for the same types, without {@code password}. The name of a format is
 * case-sensitive.
 */
class ValueFormatTest {

	@ParameterizedTest(name = "{0}")
	@CsvSource({
			"int32, INT32, INTEGER",
			"int64, INT64, INTEGER",
			"float, FLOAT, NUMBER",
			"double, DOUBLE, NUMBER",
			"byte, BYTE, STRING",
			"binary, BINARY, STRING",
			"date, DATE, STRING",
			"date-time, DATE_TIME, STRING",
			"time, TIME, STRING",
			"duration, DURATION, STRING",
			"email, EMAIL, STRING",
			"idn-email, IDN_EMAIL, STRING",
			"hostname, HOSTNAME, STRING",
			"idn-hostname, IDN_HOSTNAME, STRING",
			"ipv4, IPV4, STRING",
			"ipv6, IPV6, STRING",
			"uri, URI, STRING",
			"uri-reference, URI_REFERENCE, STRING",
			"iri, IRI, STRING",
			"iri-reference, IRI_REFERENCE, STRING",
			"uuid, UUID, STRING",
			"uri-template, URI_TEMPLATE, STRING",
			"json-pointer, JSON_POINTER, STRING",
			"relative-json-pointer, RELATIVE_JSON_POINTER, STRING",
			"regex, REGEX, STRING" })
	void ofGivesTheFormatOfItsTypeWhenTheNameIsAFormat(String name, ValueFormat format, ValueType type) {
		Optional<ValueFormat> found = ValueFormat.of(name);

		assertEquals(Optional.of(format), found, "the format with the name " + name);
		assertEquals(type, found.orElseThrow().type(), "the type of the format " + name);
	}

	@ParameterizedTest(name = "{0}")
	@EnumSource(ValueFormat.class)
	void ofGivesEachFormatWhenTheNameIsItsFormatName(ValueFormat format) {
		assertEquals(Optional.of(format), ValueFormat.of(format.formatName()));
	}

	@ParameterizedTest(name = "\"{0}\"")
	@ValueSource(strings = { "password", "int16", "date_time", "DATE", "", "INT64" })
	void ofGivesNoFormatWhenTheNameIsPasswordOrNoFormat(String name) {
		assertEquals(Optional.empty(), ValueFormat.of(name));
	}

}
