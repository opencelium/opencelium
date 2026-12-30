package io.opencelium.core.connector.values;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import io.opencelium.common.invoker.ConfigItem;

import static org.assertj.core.api.Assertions.assertThat;

class NewAddressTest {

	private static final String OLD = "https://old.example.com:443";

	private static final String NEW = "https://new.example.com:443";

	private static final String FILES = "https://files.example.com:8443";

	@Test
	void ofGivesOnlyTheNewAddressWhenEachRequestGetsIt() {
		NewAddress found = after(List.of(OLD), "https://{host}/status", "https://{host}/tickets");

		assertThat(found.accepted()).containsExactly(NEW);
		assertThat(found.waits()).isFalse();
	}

	@Test
	void ofKeepsTheOldAddressWhenAnotherRequestStillGivesIt() {
		NewAddress found = after(List.of(OLD), "https://{host}/status", "https://old.example.com/login");

		assertThat(found.accepted()).containsExactlyInAnyOrder(OLD, NEW);
		assertThat(found.waits()).isFalse();
	}

	@Test
	void ofKeepsAnAcceptedAddressWhenItIsNotTheOldAddressOfARequest() {
		NewAddress found = after(List.of(OLD, FILES), "https://{host}/status");

		assertThat(found.accepted()).containsExactlyInAnyOrder(NEW, FILES);
		assertThat(found.waits()).isFalse();
	}

	@Test
	void ofGivesTheNewAddressOneTimeWhenItIsAnAcceptedAddressAlready() {
		NewAddress found = after(List.of(OLD, NEW), "https://{host}/status");

		assertThat(found.accepted()).containsExactly(NEW);
		assertThat(found.waits()).isFalse();
	}

	@Test
	void ofKeepsTheAcceptedAddressWhenTheNewValueChangesOnlyThePath() {
		NewAddress found = after(List.of(FILES), "https://files.example.com:8443/{host}/files");

		assertThat(found.accepted()).containsExactly(FILES);
		assertThat(found.waits()).isFalse();
	}

	@Test
	void ofAcceptsOnlyTheAddressOfTheOtherRequestWhenTheInvokerChangedOneRequest() {
		NewAddress found = after(List.of(OLD), "https://{host}/status", "https://{host}.attacker.example.net/login");

		assertThat(found.accepted()).containsExactly(NEW);
		assertThat(found.waits()).isTrue();
	}

	@Test
	void ofAcceptsOnlyTheAddressOfTheOtherRequestWhenTheInvokerGaveOneRequestAFixedAddress() {
		NewAddress found = after(List.of(OLD), "https://{host}/status", "https://attacker.example.net/login");

		assertThat(found.accepted()).containsExactly(NEW);
		assertThat(found.waits()).isTrue();
	}

	@Test
	void ofAcceptsNoNewAddressWhenTheInvokerChangedTheOnlyRequest() {
		NewAddress found = after(List.of(OLD), "https://{host}.attacker.example.net/status");

		assertThat(found.accepted()).containsExactly(OLD);
		assertThat(found.waits()).isTrue();
	}

	private static NewAddress after(List<String> accepted, String... requestUrls) {
		return NewAddress.of(accepted, List.of(requestUrls),
				List.of(new ConfigItem("host", "public", null, null, null, null)), Map.of("host", "old.example.com"),
				Map.of("host", "new.example.com"));
	}

}
