package io.opencelium.core.trigger.webhook;

import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class AccessKeyTest {

	private static final int MAKES = 1_000;

	/// The access key is the last part of a link. 32 bytes need 43 characters or more of these 64 ones.
	@Test
	void makeGivesATextFor32BytesThatALinkTakesWithoutAnEscape() {
		boolean eachHasTheForm = textsOfManyMakes().stream().allMatch(text -> text.matches("[A-Za-z0-9_-]{43,}"));

		assertThat(eachHasTheForm).as("each access key has the form").isTrue();
	}

	@Test
	void makeGivesAnotherAccessKeyEachTime() {
		assertThat(textsOfManyMakes().size()).as("the number of different access keys").isEqualTo(MAKES);
	}

	/// The example "abc" of the SHA-256 standard (FIPS 180), as base64url without padding.
	@Test
	void hashGivesTheSha256HashOfTheText() {
		assertThat(new AccessKey("abc").hash()).isEqualTo("ungWv48Bz-pBQUDeXa4iI7ADYaOWF3qctBD_YfIAFa0");
	}

	@Test
	void toStringDoesNotShowTheText() {
		assertThat(new AccessKey("text-of-an-access-key").toString()).doesNotContain("text-of-an-access-key");
	}

	private static Set<String> textsOfManyMakes() {
		return IntStream.range(0, MAKES).mapToObj(_ -> AccessKey.make().text()).collect(Collectors.toSet());
	}

}
