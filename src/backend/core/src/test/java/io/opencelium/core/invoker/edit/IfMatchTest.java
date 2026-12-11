package io.opencelium.core.invoker.edit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The header {@code If-Match} of a change gives the revision number that the HTTP client read, as the strong entity tag
 * that the header {@code ETag} gives, for example {@code "8"}. A request without the header, and the header {@code *},
 * give no revision number: the change gets 428. The comparison is strong, character by character: a weak entity tag,
 * for example {@code W/"8"}, each other entity tag, a list of entity tags and a number without quotes are no revision
 * number, so the change gets 412.
 */
class IfMatchTest {

	@Test
	void ofGivesTheRevisionNumberWhenTheHeaderIsTheStrongEntityTagOfTheRevision() {
		assertThat(IfMatch.of("\"7\"")).isEqualTo(new IfMatch.Revision(7));
	}

	@Test
	void ofGivesTheRevisionNumberWhenTheRevisionHasManyDigits() {
		assertThat(IfMatch.of("\"1234567890123\"")).isEqualTo(new IfMatch.Revision(1_234_567_890_123L));
	}

	@Test
	void ofGivesMissingWhenTheRequestHasNoHeaderIfMatch() {
		assertThat(IfMatch.of(null)).isEqualTo(new IfMatch.Missing());
	}

	@Test
	void ofGivesMissingWhenTheHeaderIsAStar() {
		assertThat(IfMatch.of("*")).isEqualTo(new IfMatch.Missing());
	}

	@Test
	void ofGivesNoRevisionWhenTheHeaderIsTheWeakEntityTagOfTheRevision() {
		assertThat(IfMatch.of("W/\"7\"")).isEqualTo(new IfMatch.NoRevision());
	}

	/**
	 * The header {@code ETag} writes a revision number without a 0 at the start and without a sign, so a strong
	 * comparison finds no revision for another text. A number larger than each revision number is no revision either.
	 * A list of entity tags and a number without quotes name no revision number.
	 */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "\"07\"", "\"+7\"", "\"abc\"", "\"\"", "\"99999999999999999999999\"", "\"1\", \"2\"",
			"7" })
	void ofGivesNoRevisionWhenTheEntityTagIsNotTheWrittenFormOfARevisionNumber(String header) {
		assertThat(IfMatch.of(header)).isEqualTo(new IfMatch.NoRevision());
	}

}
