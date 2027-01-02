package io.opencelium.startup.setup.values;

import java.util.Map;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;

import static org.assertj.core.api.Assertions.assertThat;

class SpringPlaceholdersTest {

	@ParameterizedTest
	@CsvSource(delimiter = '|', textBlock = """
			${x}      | \\${x}
			a ${x} b  | a \\${x} b
			\\${y}    | \\\\${y}
			${a{b}}   | \\${a{b}}
			${a${b}}  | \\${a\\${b}}
			""")
	void escapedPutsABackslashBeforeEachPlaceholderThatABraceCloses(String text, String escaped) {
		assertThat(SpringPlaceholders.escaped(text)).isEqualTo(escaped);
	}

	/// Spring keeps a backslash before such a text, so an escape would change the value.
	@ParameterizedTest
	@ValueSource(strings = { "${z", "${a{b}", "$x", "{x}", "#{x}", "a $HOME \\ b", "" })
	void escapedChangesNothingWhenNoBraceClosesAPlaceholder(String text) {
		assertThat(SpringPlaceholders.escaped(text)).isEqualTo(text);
	}

	@ParameterizedTest
	@ValueSource(strings = { "${x}", "${known}", "\\${y}", "${a{b}}", "${a${b}}", "${a{b}", "${z", "${x:y}", "} ${x} {" })
	void startReadsTheTypedTextBackWhenItIsEscaped(String text) {
		var environment = new StandardEnvironment();
		environment.getPropertySources()
				.addFirst(new MapPropertySource("files",
						Map.of("known", "another value", "VARIABLE", SpringPlaceholders.escaped(text))));

		assertThat(environment.resolveRequiredPlaceholders("${VARIABLE}")).isEqualTo(text);
	}

}
