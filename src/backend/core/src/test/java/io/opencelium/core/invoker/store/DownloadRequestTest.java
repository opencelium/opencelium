package io.opencelium.core.invoker.store;

import java.util.List;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

/**
 * A download request is 1 of 2 forms, also when code makes it and not the reader of a body: the download of each
 * invoker without an invoker key, or 1 to {@value #MAX_KEYS} invoker keys. Any other pair of values is refused with an
 * {@link IllegalArgumentException}.
 */
class DownloadRequestTest {

	/** The largest number of invoker keys of 1 download. */
	private static final int MAX_KEYS = 100;

	@Test
	void newDownloadRequestThrowsIllegalArgumentExceptionWhenItIsNotForAllAndHasNoKey() {
		assertThatIllegalArgumentException().isThrownBy(() -> new DownloadRequest(false, List.of()));
	}

	@Test
	void newDownloadRequestThrowsIllegalArgumentExceptionWhenItIsForAllAndHasAKey() {
		assertThatIllegalArgumentException().isThrownBy(() -> new DownloadRequest(true, List.of("6f1c2a")));
	}

	@Test
	void newDownloadRequestThrowsIllegalArgumentExceptionWhenItHasOneKeyMoreThanTheLargestNumber() {
		List<String> keys = keys(MAX_KEYS + 1);

		assertThatIllegalArgumentException().isThrownBy(() -> new DownloadRequest(false, keys));
	}

	@Test
	void newDownloadRequestKeepsTheFormWhenItIsForAllAndHasNoKey() {
		DownloadRequest request = new DownloadRequest(true, List.of());

		assertThat(request.all()).as("the download of each invoker").isTrue();
		assertThat(request.keys()).as("the invoker keys").isEmpty();
	}

	@Test
	void newDownloadRequestKeepsTheKeyWhenItIsNotForAllAndHasOneKey() {
		DownloadRequest request = new DownloadRequest(false, List.of("6f1c2a"));

		assertThat(request.all()).as("the download of each invoker").isFalse();
		assertThat(request.keys()).as("the invoker keys").containsExactly("6f1c2a");
	}

	@Test
	void newDownloadRequestKeepsEachKeyInItsOrderWhenItHasTheLargestNumberOfKeys() {
		List<String> keys = keys(MAX_KEYS);

		DownloadRequest request = new DownloadRequest(false, keys);

		assertThat(request.keys()).as("the invoker keys").containsExactlyElementsOf(keys);
	}

	/** Different invoker keys in the order of their numbers. */
	private static List<String> keys(int count) {
		return IntStream.rangeClosed(1, count).mapToObj(number -> "key-" + number).toList();
	}

}
