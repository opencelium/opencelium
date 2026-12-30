package io.opencelium.core.trigger.shared;

import java.util.Map;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class BodyResultTest {

	@Test
	void toStringOfAReadBodyShowsNoFieldNameAndNoValueWhenTheBodyHasASecret() {
		assertThat(new BodyResult.Read(Map.of("signatureKey", "s3cr3t-value"))).hasToString("Read[fields=1]");
	}

}
