package io.opencelium.core.auth.totp;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.IndexField;
import org.springframework.data.mongodb.core.index.IndexInfo;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.tenant.TenantDocument;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.MongoIntegrationTest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

/**
 * MongoDB removes a challenge record by itself after the end of its TOTP challenge, and a tenant has no 2 challenge
 * records with 1 hash of a TOTP challenge: the end of a login finds its record by that hash. The indexes exist after
 * the start of the application.
 */
@MongoIntegrationTest
class TotpChallengeIndexesTest {

	private static final String TENANT = TenantId.SELF_HOST.value();

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, TotpChallengeIndexesTest.class, () -> dataDir);
	}

	/** The plain template: an index applies to each write, with or without the tenant limit. */
	@Autowired
	MongoTemplate mongo;

	@BeforeEach
	void removeTheChallengeRecords() {
		mongo.remove(new Query(), TotpChallengeRecord.class);
	}

	@Test
	void indexesHaveATtlIndexOnTheEndOfTheTotpChallenge() {
		IndexInfo index = indexOn(List.of(TotpChallengeRecord.EXPIRES_AT));

		assertThat(index).as("the index on the end of the TOTP challenge").isNotNull();
		assertThat(index.getExpireAfter()).contains(Duration.ZERO);
	}

	@Test
	void indexesHaveAUniqueIndexOnTheTenantAndTheHashOfTheTotpChallenge() {
		IndexInfo index = indexOn(List.of(TenantDocument.TENANT_ID, TotpChallengeRecord.CHALLENGE_HASH));

		assertThat(index).as("the index on the tenant and the hash of the TOTP challenge").isNotNull();
		assertThat(index.isUnique()).as("the index is unique").isTrue();
	}

	@Test
	void insertFailsForASecondChallengeRecordWithTheSameHashInOneTenant() {
		mongo.insert(challengeRecord("hash-of-a-totp-challenge", "user-1"));

		assertThatExceptionOfType(DuplicateKeyException.class)
			.isThrownBy(() -> mongo.insert(challengeRecord("hash-of-a-totp-challenge", "user-2")));
	}

	/** The index with exactly these fields, in this order; {@code null} when the collection has none. */
	private IndexInfo indexOn(List<String> fields) {
		return mongo.indexOps(TotpChallengeRecord.class).getIndexInfo().stream()
			.filter(info -> info.getIndexFields().stream().map(IndexField::getKey).toList().equals(fields))
			.findFirst().orElse(null);
	}

	private static TotpChallengeRecord challengeRecord(String challengeHash, String userId) {
		return new TotpChallengeRecord(null, TENANT, challengeHash, userId, Instant.now().plus(Duration.ofMinutes(5)));
	}

}
