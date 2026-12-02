package io.opencelium.core.user;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

class CreateAdminCommandTest {

	@Test
	void toStringMasksThePassword() {
		var command = new CreateAdminCommand("admin", "s3cret-Pass".toCharArray());

		assertThat(command.toString()).contains("username=admin").contains("password=****").doesNotContain("s3cret");
	}

	@Test
	void constructorRejectsABlankUsername() {
		assertThatIllegalArgumentException()
				.isThrownBy(() -> new CreateAdminCommand(" ", "pw".toCharArray()))
				.withMessageContaining("username");
	}

	@Test
	void constructorRejectsAnEmptyPassword() {
		assertThatIllegalArgumentException()
				.isThrownBy(() -> new CreateAdminCommand("admin", new char[0]))
				.withMessageContaining("password");
	}

}
