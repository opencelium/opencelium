package io.opencelium.core.invoker.store;

import java.util.Locale;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** The invoker name is not case-sensitive: the name key is the name in lower case, the same in each locale. */
class InvokerNamesTest {

	@Test
	void nameKeyGivesOneKeyWhenTwoNamesDifferOnlyInTheCaseOfTheirLetters() {
		assertThat(InvokerNames.nameKey("GitHub")).isEqualTo("github");
		assertThat(InvokerNames.nameKey("GITHUB")).isEqualTo("github");
		assertThat(InvokerNames.nameKey("Äpfel Desk")).isEqualTo("äpfel desk");
	}

	/** In the Turkish locale, the lower case of {@code I} is the dotless {@code ı}. */
	@Test
	void nameKeyGivesTheSameKeyWhenTheDefaultLocaleIsTurkish() {
		Locale before = Locale.getDefault();
		try {
			Locale.setDefault(Locale.forLanguageTag("tr-TR"));

			assertThat(InvokerNames.nameKey("INVOKER TITLE")).isEqualTo("invoker title");
		}
		finally {
			Locale.setDefault(before);
		}
	}

}
