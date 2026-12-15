package io.opencelium.core.connector.store;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.dao.DuplicateKeyException;

import io.opencelium.common.acl.AccessLevel;
import io.opencelium.common.secret.SecretProvider;
import io.opencelium.common.secret.SecretReference;
import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.authz.ResourceAccess;
import io.opencelium.core.authz.ResourceAccessDeniedException;
import io.opencelium.core.connector.shared.ConnectorFields;
import io.opencelium.core.connector.shared.FieldError;
import io.opencelium.core.connector.shared.FieldProblem;
import io.opencelium.core.connector.values.ConnectorValues;
import io.opencelium.core.connector.values.ValueError;
import io.opencelium.core.connector.values.ValueProblem;
import io.opencelium.core.invoker.items.InvokerItem;
import io.opencelium.core.invoker.items.InvokerItems;
import io.opencelium.core.invoker.items.ItemAccess;
import io.opencelium.core.user.UsernameLookup;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.params.provider.Arguments.arguments;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;

/**
 * The make of a connector from its body as the JSON form gives it, not examined yet.
 * <p>
 * The secrets of a make. Core keeps each protected value as 1 secret of the tenant of the owner, before it inserts the
 * connector, and it zeroes the bytes of each value after its write, also after a write that fails. A make that stops
 * after a secret write keeps no secret: when the second secret write fails, core deletes the first secret and inserts
 * no connector, and when the insert meets a connector name of the owner, core deletes the new secrets and gives the
 * result of a name in use.
 * <p>
 * Core examines the body against the body table itself, and a make with a field that breaks a rule of the body table
 * writes no secret. A JSON {@code null} in an optional field means that the body does not give the field, and in a
 * necessary field that the field is missing. 1 result names each field and each item that breaks a rule. When the
 * field {@code invoker} breaks a rule, core reads no invoker and examines no value. When the field {@code values} is
 * neither a JSON object nor {@code null}, core names that field only.
 * <p>
 * A change of the fields whose conditional update matches nothing reads the connector again: a connector with the access
 * level edit gives another revision number, no connector gives the result of an unknown key, and an access level below
 * edit gives the refusal of the access control.
 */
class ConnectorServiceTest {

	private static final TenantId TENANT = TenantId.of("tenant-a");

	private static final UserPrincipal OWNER = new UserPrincipal("user-1", TENANT, "session-1", Set.of());

	private static final String INVOKER_KEY = "invoker-1";

	private static final String CONNECTOR_KEY = "6f1c2a";

	private static final String SECRET_FAILURE = "the secret storage is down";

	/** An invoker with 1 public and 2 protected items. */
	private static final List<InvokerItem> ITEMS = List.of(
			new InvokerItem("url", ItemAccess.PUBLIC, true, "https://desk.example.com"),
			new InvokerItem("apiKey", ItemAccess.PROTECTED, true, null),
			new InvokerItem("webhookSecret", ItemAccess.PROTECTED, false, null));

	private final InvokerItems invokerItems = mock(InvokerItems.class);

	private final ConnectorRepository connectors = mock(ConnectorRepository.class);

	private final UsernameLookup users = mock(UsernameLookup.class);

	private final ResourceAccess access = mock(ResourceAccess.class);

	private final RecordingSecrets secrets = new RecordingSecrets();

	private final ConnectorService service = new ConnectorService(invokerItems, new ConnectorValues(), secrets,
			connectors, users, access);

	private final String apiKey = secretValue();

	private final String webhookSecret = secretValue();

	@BeforeEach
	void anInvokerWithTwoProtectedItemsForTheOwner() {
		given(invokerItems.itemsForView(OWNER.userId(), INVOKER_KEY)).willReturn(Optional.of(ITEMS));
		given(users.usernamesOf(any())).willReturn(Map.of(OWNER.userId(), "alice"));
	}

	@Test
	void makeDeletesTheFirstSecretAndInsertsNoConnectorWhenTheSecondSecretWriteFails() {
		secrets.failingStore = 2;

		assertThatThrownBy(() -> service.make(OWNER, twoProtectedValues()))
			.isExactlyInstanceOf(IllegalStateException.class)
			.hasMessage(SECRET_FAILURE);

		assertThat(secrets.stored).as("the secrets that core wrote").hasSize(1);
		assertThat(secrets.kept).as("the secrets that the storage keeps").isEmpty();
		assertThat(secrets.plaintexts).as("the bytes that core gave to the secret storage, also for the failed write")
			.hasSize(2)
			.allSatisfy(bytes -> assertThat(bytes).as("the bytes of 1 value").isNotEmpty().containsOnly((byte) 0));
		then(connectors).should(never()).insert(any());
	}

	@Test
	void makeKeepsEachProtectedValueAsItsOwnSecretOfTheTenantOfTheOwnerWhenTheBodyHasTwo() {
		MakeResult result = service.make(OWNER, twoProtectedValues());

		assertThat(result).as("the result").isInstanceOf(MakeResult.Made.class);
		assertThat(secrets.kept.values()).as("the values that the storage keeps")
			.containsExactlyInAnyOrder(apiKey, webhookSecret);
		assertThat(secrets.stored).as("the secrets that core wrote")
			.extracting(SecretReference::owner)
			.containsOnly(TENANT);
	}

	@Test
	void makeZeroesTheBytesOfEachProtectedValueAfterItsWrite() {
		service.make(OWNER, twoProtectedValues());

		assertThat(secrets.plaintexts).as("the bytes that core gave to the secret storage")
			.hasSize(2)
			.allSatisfy(bytes -> assertThat(bytes).as("the bytes of 1 value").isNotEmpty().containsOnly((byte) 0));
	}

	/** 2 makes with 1 connector name at the same time: the unique index refuses the second insert. */
	@Test
	void makeDeletesItsNewSecretsAndGivesNameInUseWhenTheInsertMeetsAConnectorNameOfTheOwner() {
		willThrow(new DuplicateKeyException("the connector name is in use")).given(connectors).insert(any());

		MakeResult result = service.make(OWNER, twoProtectedValues());

		assertThat(result).as("the result").isInstanceOf(MakeResult.NameInUse.class);
		assertThat(secrets.stored).as("the secrets that core wrote").hasSize(2);
		assertThat(secrets.kept).as("the secrets that the storage keeps").isEmpty();
	}

	/** The body breaks 1 rule of the body table, and each of its values obeys the value rules. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("bodyTableBreaks")
	void makeGivesTheFieldErrorWhenAFieldBreaksARuleOfTheBodyTable(String form, Consumer<Map<String, Object>> change,
			FieldError error) {
		Map<String, Object> fields = twoProtectedValueFields();
		change.accept(fields);

		MakeResult result = service.make(OWNER, new MakeBody(fields));

		assertThat(result).isInstanceOfSatisfying(MakeResult.Invalid.class, invalid -> {
			assertThat(invalid.fields()).as("the field errors").containsExactly(error);
			assertThat(invalid.items()).as("the item errors").isEmpty();
		});
		assertThat(secrets.stored).as("the secrets that core wrote").isEmpty();
	}

	static Stream<Arguments> bodyTableBreaks() {
		return Stream.of(
				arguments("a field outside the body table", change(fields -> fields.put("proxy", "on")),
						new FieldError("proxy", FieldProblem.UNKNOWN_FIELD)),
				arguments("no name", change(fields -> fields.remove("name")),
						new FieldError("name", FieldProblem.MISSING_FIELD)),
				arguments("a name that is null", change(fields -> fields.put("name", null)),
						new FieldError("name", FieldProblem.MISSING_FIELD)),
				arguments("a name that is no text", change(fields -> fields.put("name", 42)),
						new FieldError("name", FieldProblem.WRONG_TYPE)),
				arguments("a name with a control character", change(fields -> fields.put("name", "Desk\tProd")),
						new FieldError("name", FieldProblem.CONTROL_CHARACTER)),
				arguments("a time limit of 0 seconds", change(fields -> fields.put("timeoutSeconds", 0)),
						new FieldError("timeoutSeconds", FieldProblem.OUTSIDE_LIMITS)),
				arguments("a TLS certificate check that is a text", change(fields -> fields.put("tlsCertificateCheck",
						"false")), new FieldError("tlsCertificateCheck", FieldProblem.WRONG_TYPE)));
	}

	@Test
	void makeGivesTheFieldErrorsAndTheItemErrorsInOneResultWhenTheBodyBreaksBothKindsOfRules() {
		Map<String, Object> fields = fieldsWith(Map.of("apiKey", apiKey, "region", "eu"));
		fields.put("timeoutSeconds", 0);

		MakeResult result = service.make(OWNER, new MakeBody(fields));

		assertThat(result).isInstanceOfSatisfying(MakeResult.Invalid.class, invalid -> {
			assertThat(invalid.fields()).as("the field errors")
				.containsExactly(new FieldError("timeoutSeconds", FieldProblem.OUTSIDE_LIMITS));
			assertThat(invalid.items()).as("the item errors")
				.containsExactly(new ValueError("region", ValueProblem.UNKNOWN_ITEM));
		});
		assertThat(secrets.stored).as("the secrets that core wrote").isEmpty();
	}

	/** The invoker key is no text, so core reads no invoker and examines no value: {@code region} gets no error. */
	@Test
	void makeGivesOnlyTheInvokerFieldErrorWhenTheInvokerFieldIsNoText() {
		Map<String, Object> fields = fieldsWith(Map.of("apiKey", apiKey, "region", "eu"));
		fields.put("invoker", 42);

		MakeResult result = service.make(OWNER, new MakeBody(fields));

		assertThat(result).isInstanceOfSatisfying(MakeResult.Invalid.class, invalid -> {
			assertThat(invalid.fields()).as("the field errors")
				.containsExactly(new FieldError("invoker", FieldProblem.WRONG_TYPE));
			assertThat(invalid.items()).as("the item errors").isEmpty();
		});
		assertThat(secrets.stored).as("the secrets that core wrote").isEmpty();
	}

	/** The values are no JSON object, so core examines no value: the required item {@code apiKey} gets no error. */
	@Test
	void makeGivesOnlyTheValuesFieldErrorWhenTheValuesAreNoJsonObject() {
		Map<String, Object> fields = twoProtectedValueFields();
		fields.put("values", List.of(apiKey));

		MakeResult result = service.make(OWNER, new MakeBody(fields));

		assertThat(result).isInstanceOfSatisfying(MakeResult.Invalid.class, invalid -> {
			assertThat(invalid.fields()).as("the field errors")
				.containsExactly(new FieldError("values", FieldProblem.WRONG_TYPE));
			assertThat(invalid.items()).as("the item errors").isEmpty();
		});
		assertThat(secrets.stored).as("the secrets that core wrote").isEmpty();
	}

	/** A JSON {@code null} in the optional field {@code values} means no values, so only the required item misses. */
	@Test
	void makeGivesOnlyTheMissingRequiredItemWhenTheValuesAreNull() {
		Map<String, Object> fields = twoProtectedValueFields();
		fields.put("values", null);

		MakeResult result = service.make(OWNER, new MakeBody(fields));

		assertThat(result).isInstanceOfSatisfying(MakeResult.Invalid.class, invalid -> {
			assertThat(invalid.fields()).as("the field errors").isEmpty();
			assertThat(invalid.items()).as("the item errors")
				.containsExactly(new ValueError("apiKey", ValueProblem.MISSING_VALUE));
		});
		assertThat(secrets.stored).as("the secrets that core wrote").isEmpty();
	}

	/**
	 * Another write changed the connector after the read for the change, so the conditional update matches nothing,
	 * and the read again finds the connector with the access level edit: the result is another revision number.
	 */
	@Test
	void changeFieldsGivesRevisionMismatchWhenTheUpdateMatchesNothingAndTheConnectorIsStillThere() {
		ConnectorFields fields = new ConnectorFields("Desk Test", null, 30);
		given(connectors.updateFields(OWNER.userId(), CONNECTOR_KEY, 1, fields)).willReturn(false);
		given(connectors.findWithAccessByKey(OWNER.userId(), CONNECTOR_KEY))
			.willReturn(Optional.of(storedConnector(2)));
		given(access.require(eq(OWNER.userId()), any(), eq(AccessLevel.EDIT)))
			.willReturn(Optional.of(AccessLevel.ADMIN));

		FieldsChangeResult result = service.changeFields(OWNER, CONNECTOR_KEY, 1, fields);

		assertThat(result).isEqualTo(new FieldsChangeResult.RevisionMismatch());
	}

	/** The connector is gone, or no longer open to the sender, after the read for the change. */
	@Test
	void changeFieldsGivesNotFoundWhenTheUpdateMatchesNothingAndTheReadAgainFindsNoConnector() {
		ConnectorFields fields = new ConnectorFields("Desk Test", null, 30);
		given(connectors.updateFields(OWNER.userId(), CONNECTOR_KEY, 1, fields)).willReturn(false);
		given(connectors.findWithAccessByKey(OWNER.userId(), CONNECTOR_KEY)).willReturn(Optional.empty());

		FieldsChangeResult result = service.changeFields(OWNER, CONNECTOR_KEY, 1, fields);

		assertThat(result).isEqualTo(new FieldsChangeResult.NotFound());
	}

	/** The access level of the sender dropped below edit after the read for the change. */
	@Test
	void changeFieldsThrowsResourceAccessDeniedWhenTheUpdateMatchesNothingAndTheAccessLevelIsBelowEditNow() {
		ConnectorFields fields = new ConnectorFields("Desk Test", null, 30);
		given(connectors.updateFields(OWNER.userId(), CONNECTOR_KEY, 1, fields)).willReturn(false);
		given(connectors.findWithAccessByKey(OWNER.userId(), CONNECTOR_KEY))
			.willReturn(Optional.of(storedConnector(1)));
		given(access.require(eq(OWNER.userId()), any(), eq(AccessLevel.EDIT)))
			.willThrow(new ResourceAccessDeniedException());

		assertThatThrownBy(() -> service.changeFields(OWNER, CONNECTOR_KEY, 1, fields))
			.isExactlyInstanceOf(ResourceAccessDeniedException.class);
	}

	/** A stored connector of the owner without values and without ACL entries. */
	private static ConnectorDocument storedConnector(long revision) {
		return new ConnectorDocument(CONNECTOR_KEY, TENANT.value(), OWNER.userId(), "Desk Prod", "desk prod", null,
				INVOKER_KEY, 30, true, List.of(), List.of(), revision);
	}

	private MakeBody twoProtectedValues() {
		return new MakeBody(twoProtectedValueFields());
	}

	/** A valid body with the 2 protected values; a test can change it. */
	private Map<String, Object> twoProtectedValueFields() {
		return fieldsWith(Map.of("apiKey", apiKey, "webhookSecret", webhookSecret));
	}

	/**
	 * @param values the field {@code values}
	 * @return a body with the necessary fields, the invoker key of the owner and the values; a test can change it
	 */
	private static Map<String, Object> fieldsWith(Map<String, ?> values) {
		Map<String, Object> fields = new LinkedHashMap<>();
		fields.put("name", "Desk Prod");
		fields.put("invoker", INVOKER_KEY);
		fields.put("values", values);
		return fields;
	}

	private static Consumer<Map<String, Object>> change(Consumer<Map<String, Object>> change) {
		return change;
	}

	/** A value that occurs in no other place; letters, digits and hyphens only. */
	private static String secretValue() {
		return "Key-" + UUID.randomUUID();
	}

	/**
	 * A secret storage in memory. It keeps a copy of each value, as a storage keeps its ciphertext, and it records the
	 * array that core gave it, also for a store that fails, so that a test sees whether core zeroed it after the write.
	 * The store with the number {@link #failingStore} fails, and no secret is kept for it.
	 */
	private static final class RecordingSecrets implements SecretProvider {

		private final List<SecretReference> stored = new ArrayList<>();

		private final Map<SecretReference, String> kept = new LinkedHashMap<>();

		private final List<byte[]> plaintexts = new ArrayList<>();

		private int stores;

		/** The number of the store that fails, from 1; 0 for no failure. */
		private int failingStore;

		@Override
		public SecretReference store(TenantId owner, byte[] plaintext) {
			stores++;
			plaintexts.add(plaintext);
			if (stores == failingStore) {
				throw new IllegalStateException(SECRET_FAILURE);
			}
			SecretReference reference = new SecretReference(owner, "secret-" + stores);
			stored.add(reference);
			kept.put(reference, new String(plaintext, StandardCharsets.UTF_8));
			return reference;
		}

		@Override
		public byte[] read(SecretReference reference) {
			throw new UnsupportedOperationException("A make never reads a secret.");
		}

		@Override
		public void delete(SecretReference reference) {
			kept.remove(reference);
		}

	}

}
