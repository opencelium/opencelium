package io.opencelium.core;

import org.junit.jupiter.api.Test;
import org.springframework.test.context.cache.ContextCacheUtils;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The number of Spring contexts that a test JVM keeps. Each integration test class has its own database and so its own
 * context, which no later class uses again. With the default of Spring, 32 contexts, the contexts of the finished
 * classes fill the heap, and a test with a large body fails with an {@link OutOfMemoryError}.
 */
class ContextCacheSizeTest {

	@Test
	void retrieveMaxCacheSizeGivesOneContext() {
		assertThat(ContextCacheUtils.retrieveMaxCacheSize()).isEqualTo(1);
	}

}
