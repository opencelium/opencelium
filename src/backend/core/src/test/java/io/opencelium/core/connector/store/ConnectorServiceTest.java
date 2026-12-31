package io.opencelium.core.connector.store;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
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
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.DuplicateKeyException;

import io.opencelium.common.acl.AccessLevel;
import io.opencelium.common.acl.AccessRule;
import io.opencelium.common.secret.SecretProvider;
import io.opencelium.common.secret.SecretReference;
import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.authz.ResourceAccess;
import io.opencelium.core.authz.ResourceAccessDeniedException;
import io.opencelium.core.connector.shared.ConnectorFields;
import io.opencelium.core.connector.shared.ConnectorProxy;
import io.opencelium.core.connector.shared.ConnectorView;
import io.opencelium.core.connector.shared.FieldError;
import io.opencelium.core.connector.shared.FieldProblem;
import io.opencelium.core.connector.shared.SessionState;
import io.opencelium.core.connector.shared.TestResult;
import io.opencelium.core.connector.store.ConnectorDocument.StoredValue;
import io.opencelium.core.connector.values.ConnectorValues;
import io.opencelium.core.connector.values.ValueError;
import io.opencelium.core.connector.values.ValueProblem;
import io.opencelium.core.connector.variables.ConnectorReferences;
import io.opencelium.core.invoker.items.InvokerItem;
import io.opencelium.core.invoker.items.InvokerItems;
import io.opencelium.core.invoker.items.InvokerParts;
import io.opencelium.core.invoker.items.ItemAccess;
import io.opencelium.core.user.UsernameLookup;
import io.opencelium.core.variables.connectors.ConnectorGlobalVariables;
import io.opencelium.execution.testsupport.fixture.HashCodes;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.params.provider.Arguments.arguments;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willAnswer;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;

/**
 * The make of a connector from its body as the JSON form gives it, not examined yet.
 * <p>
 * The secrets of a make. Core keeps each protected value as 1 secret of the tenant of the owner, before it inserts the
 * connector, and it zeroes the bytes of each value after its write, also after a write that fails. When the
 * second secret write fails, core deletes the first secret and inserts no connector. When the insert meets a connector
 * name of the owner, core deletes the new secrets and gives the result of a name in use.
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
 * <p>
 * The change of the values. Core reads the connector with the access level edit, compares the revision number, reads
 * the items of the invoker with the access level view, and examines the values and the rule of a kept credential before
 * the first write; a change that it refuses writes nothing. A value rule that the change breaks is the whole refusal,
 * without a kept-credential error. Core decides from the stored owner whether the sender is the owner, so the tenant
 * admin gives each kept credential again and the owner gives none; a check that stays off is no change to off. The
 * writes go in 1 order: each new secret, then 1 conditional update with the revision number, then the delete of each
 * replaced or removed secret, also of each secret of an item that the invoker no longer has or that is private now.
 * The update keeps the secret ID of each secret that stays, and the stored text of an item that is protected now
 * becomes a new secret. An update that matches nothing deletes the new secrets and no old secret, and a secret write
 * that fails deletes the new secrets of the change and makes no update. A secret delete that fails after the update
 * leaves the change kept and writes 1 warning with the connector key and the number of secrets, and no secret ID. A
 * change that turns the TLS certificate check off writes 1 warning with the connector key, the name, the owner and the
 * sender; a change that leaves it off, and a refused change, write none. The change decrypts no secret.
 * <p>
 * The delete of 1 connector. Core deletes the connector document first and then each secret that it names, so no
 * connector names a deleted secret. A secret delete that fails leaves the delete complete: core deletes each other
 * secret, gives the result of a delete, and writes 1 warning with the connector key and the number of secrets that
 * stay, and no secret ID. A connector that the sender cannot see gives the result of an unknown key and deletes
 * nothing, and an access level below delete gives the refusal of the access control without a key and deletes
 * nothing. The delete decrypts no secret.
 * <p>
 * The read of a connector for its test ends in a short time also when many of its addresses have 1 hash code.
 * <p>
 * The delete of a list of connectors deletes each connector of the list or none. Core examines each key before the
 * first delete: a key without a connector that the sender can see is a result that names that key, and an access level
 * below delete on a connector is the refusal of the access control that names its key; in both cases core deletes no
 * connector and no secret, and the unknown key comes before the refusal. A key that the list names 2 times counts 1
 * time. Core deletes each connector document before the secrets of that document, and a secret delete that fails
 * leaves the delete complete with 1 warning with the connector key and the number of secrets that stay, and no secret
 * ID.
 */
@ExtendWith(OutputCaptureExtension.class)
class ConnectorServiceTest {

	private static final TenantId TENANT = TenantId.of("tenant-a");

	private static final UserPrincipal OWNER = new UserPrincipal("user-1", TENANT, "session-1", Set.of());

	/** Another OpenCelium user, to whom the access control gives the access level admin on each connector. */
	private static final UserPrincipal TENANT_ADMIN = new UserPrincipal("user-9", TENANT, "session-9", Set.of());

	private static final String OWNER_USERNAME = "alice";

	private static final String ADMIN_USERNAME = "carol";

	private static final String INVOKER_KEY = "invoker-1";

	private static final String CONNECTOR_KEY = "6f1c2a";

	/** The key of the second connector of a delete of a list, which another OpenCelium user owns. */
	private static final String SECOND_KEY = "9b3e07";

	/** A connector key that no connector of the tenant has. */
	private static final String UNKNOWN_KEY = "c4d8e1";

	/** The ID of the OpenCelium user who owns the second connector of a delete of a list. */
	private static final String SECOND_OWNER_ID = "user-2";

	/** The secret ID of the stored value of {@code apiKey} of the second connector. */
	private static final String SECOND_API_KEY_ID = "second-api-key";

	/** The secret ID of the stored value of {@code webhookSecret} of the second connector. */
	private static final String SECOND_WEBHOOK_ID = "second-webhook-secret";

	private static final String SECRET_FAILURE = "the secret storage is down";

	private static final String DELETE_FAILURE = "the secret storage refuses the delete";

	/** The revision number of the stored connector of a change of the values. */
	private static final long REVISION = 3;

	private static final String STORED_URL = "https://desk.example.org";

	private static final String NEW_URL = "https://desk.example.net";

	/** The secret ID of the stored value of {@code apiKey}. */
	private static final String STORED_API_KEY_ID = "stored-api-key";

	/** The secret ID of the stored value of {@code webhookSecret}. */
	private static final String STORED_WEBHOOK_ID = "stored-webhook-secret";

	/** The secret ID of a stored value of an item that the invoker no longer has. */
	private static final String STORED_OLD_TOKEN_ID = "stored-old-token";

	/** The secret ID of the kept value {@code accessToken} of a connector session. */
	private static final String SESSION_TOKEN_ID = "session-token";

	/** The secret ID of the kept value {@code sessionId} of a connector session. */
	private static final String SESSION_ID_ID = "session-id";

	/** The entry of the conditional update of the values in the recorded writes. */
	private static final String UPDATE = "update";

	private static final String MASK = ConnectorValues.MASK;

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

	private final ConnectorService service = new ConnectorService(invokerItems, new ConnectorValues(),
			new ConnectorReferences(mock(ConnectorGlobalVariables.class)), secrets, connectors, users, access,
			Clock.systemUTC());

	private final String apiKey = secretValue();

	private final String webhookSecret = secretValue();

	/** The value of the stored secret {@value #STORED_API_KEY_ID}. */
	private final String oldApiKey = secretValue();

	/** The value of the stored secret {@value #STORED_WEBHOOK_ID}. */
	private final String oldWebhookSecret = secretValue();

	/** Each conditional update of the values, in its order. */
	private final List<Update> updates = new ArrayList<>();

	@BeforeEach
	void anInvokerWithTwoProtectedItemsForTheOwner() {
		given(invokerItems.partsForView(OWNER, INVOKER_KEY))
			.willReturn(Optional.of(new InvokerParts(ITEMS, List.of())));
		given(users.usernamesOf(any()))
			.willReturn(Map.of(OWNER.userId(), OWNER_USERNAME, TENANT_ADMIN.userId(), ADMIN_USERNAME));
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
				arguments("a field outside the body table", change(fields -> fields.put("schedule", "on")),
						new FieldError("schedule", FieldProblem.UNKNOWN_FIELD)),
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
		ConnectorFields fields = new ConnectorFields("Desk Test", null, 30, null);
		given(connectors.updateFields(OWNER.userId(), CONNECTOR_KEY, 1, fields, false)).willReturn(Optional.empty());
		given(connectors.findWithAccessByKey(OWNER.userId(), CONNECTOR_KEY))
			.willReturn(Optional.of(storedConnector(2)));
		given(access.require(eq(OWNER.userId()), any(), eq(AccessLevel.EDIT)))
			.willReturn(Optional.of(AccessLevel.ADMIN));

		FieldsChangeResult result = service.changeFields(OWNER, CONNECTOR_KEY, 1, fields, 30);

		assertThat(result).isEqualTo(new FieldsChangeResult.RevisionMismatch());
	}

	/** The connector is gone, or no longer open to the sender, after the read for the change. */
	@Test
	void changeFieldsGivesNotFoundWhenTheUpdateMatchesNothingAndTheReadAgainFindsNoConnector() {
		ConnectorFields fields = new ConnectorFields("Desk Test", null, 30, null);
		given(connectors.updateFields(OWNER.userId(), CONNECTOR_KEY, 1, fields, false)).willReturn(Optional.empty());
		given(connectors.findWithAccessByKey(OWNER.userId(), CONNECTOR_KEY))
			.willReturn(Optional.of(storedConnector(1)), Optional.empty());
		given(access.require(eq(OWNER.userId()), any(), eq(AccessLevel.EDIT)))
			.willReturn(Optional.of(AccessLevel.ADMIN));

		FieldsChangeResult result = service.changeFields(OWNER, CONNECTOR_KEY, 1, fields, 30);

		assertThat(result).isEqualTo(new FieldsChangeResult.NotFound());
	}

	/** The access level of the sender dropped below edit after the read for the change. */
	@Test
	void changeFieldsThrowsResourceAccessDeniedWhenTheUpdateMatchesNothingAndTheAccessLevelIsBelowEditNow() {
		ConnectorFields fields = new ConnectorFields("Desk Test", null, 30, null);
		given(connectors.updateFields(OWNER.userId(), CONNECTOR_KEY, 1, fields, false)).willReturn(Optional.empty());
		given(connectors.findWithAccessByKey(OWNER.userId(), CONNECTOR_KEY))
			.willReturn(Optional.of(storedConnector(1)));
		given(access.require(eq(OWNER.userId()), any(), eq(AccessLevel.EDIT)))
			.willReturn(Optional.of(AccessLevel.ADMIN))
			.willThrow(new ResourceAccessDeniedException());

		assertThatThrownBy(() -> service.changeFields(OWNER, CONNECTOR_KEY, 1, fields, 30))
			.isExactlyInstanceOf(ResourceAccessDeniedException.class);
		then(connectors).should().updateFields(OWNER.userId(), CONNECTOR_KEY, 1, fields, false);
	}

	/**
	 * A test writes a connector session after the read of the change and before its update, which keeps the revision
	 * number. The update gives the connector as it was before it, so the change deletes the secrets of that connector
	 * session and not of an earlier read, which had none.
	 */
	@Test
	void changeValuesDeletesTheSecretsOfTheConnectorSessionThatTheUpdateRemovedWhenATestWroteItAfterTheRead() {
		aStoredConnector(OWNER, true);
		willAnswer(call -> {
			secrets.writes.add(UPDATE);
			return Optional.of(withSession(connectorWith("Desk Prod", true, storedValues(), REVISION)));
		}).given(connectors).updateValues(any(), any(), anyLong(), any(), anyBoolean(), any(), any(), any(),
				anyBoolean());

		ValuesChangeResult result = service.changeValues(OWNER, CONNECTOR_KEY, REVISION,
				valuesBody("apiKey", secretValue()), true, false, null);

		assertThat(result).as("the result").isInstanceOf(ValuesChangeResult.Changed.class);
		assertThat(secrets.writes).as("the writes in their order")
			.containsExactly(storeOf(1), UPDATE, deleteOf(STORED_API_KEY_ID), deleteOf(SESSION_TOKEN_ID),
					deleteOf(SESSION_ID_ID));
	}

	@Test
	void changeFieldsDeletesTheSecretsOfTheConnectorSessionThatTheUpdateRemovedWhenTheTimeLimitChanges() {
		ConnectorFields fields = new ConnectorFields("Desk Prod", null, 45, null);
		given(connectors.findWithAccessByKey(OWNER.userId(), CONNECTOR_KEY))
			.willReturn(Optional.of(storedConnector(1)));
		given(access.require(eq(OWNER.userId()), any(), eq(AccessLevel.EDIT)))
			.willReturn(Optional.of(AccessLevel.ADMIN));
		given(connectors.updateFields(OWNER.userId(), CONNECTOR_KEY, 1, fields, true))
			.willReturn(Optional.of(withSession(storedConnector(1))));

		FieldsChangeResult result = service.changeFields(OWNER, CONNECTOR_KEY, 1, fields, 30);

		assertThat(result).as("the result").isEqualTo(new FieldsChangeResult.Changed(2, true));
		assertThat(secrets.writes).as("the writes").containsExactly(deleteOf(SESSION_TOKEN_ID), deleteOf(SESSION_ID_ID));
	}

	/** The update keeps the connector session when the time limit stays, so core deletes no secret of it. */
	@Test
	void changeFieldsDeletesNoSecretOfTheConnectorSessionWhenTheTimeLimitStays() {
		ConnectorFields fields = new ConnectorFields("Desk Test", null, 30, null);
		given(connectors.findWithAccessByKey(OWNER.userId(), CONNECTOR_KEY))
			.willReturn(Optional.of(storedConnector(1)));
		given(access.require(eq(OWNER.userId()), any(), eq(AccessLevel.EDIT)))
			.willReturn(Optional.of(AccessLevel.ADMIN));
		given(connectors.updateFields(OWNER.userId(), CONNECTOR_KEY, 1, fields, false))
			.willReturn(Optional.of(withSession(storedConnector(1))));

		FieldsChangeResult result = service.changeFields(OWNER, CONNECTOR_KEY, 1, fields, 30);

		assertThat(result).as("the result").isEqualTo(new FieldsChangeResult.Changed(2, false));
		assertThat(secrets.writes).as("the writes").isEmpty();
	}

	/** Many new secrets take time, so a lock can come after the first examination of the sender. */
	@Test
	void changeValuesDeletesTheNewSecretAndMakesNoUpdateWhenTheSenderIsLockedDuringTheSecretWrite() {
		aStoredConnector(OWNER, true);
		willAnswer(call -> {
			if (!secrets.writes.isEmpty()) {
				throw new ResourceAccessDeniedException();
			}
			return null;
		}).given(access).requireActiveSender(eq(OWNER.userId()), any());

		assertThatThrownBy(() -> service.changeValues(OWNER, CONNECTOR_KEY, REVISION,
				valuesBody("apiKey", secretValue()), true, false, null))
			.isExactlyInstanceOf(ResourceAccessDeniedException.class);

		assertThat(secrets.writes).as("the writes in their order").containsExactly(storeOf(1), deleteOf(secretId(1)));
	}

	@Test
	void changeValuesWritesTheNewSecretThenTheUpdateThenDeletesTheReplacedSecretWhenTheOwnerReplacesAProtectedValue() {
		aStoredConnector(OWNER, true);
		String newApiKey = secretValue();

		ValuesChangeResult result = service.changeValues(OWNER, CONNECTOR_KEY, REVISION,
				valuesBody("apiKey", newApiKey), true, false, null);

		assertThat(result).as("the result").isInstanceOf(ValuesChangeResult.Changed.class);
		assertThat(secrets.writes).as("the writes in their order")
			.containsExactly(storeOf(1), UPDATE, deleteOf(STORED_API_KEY_ID));
		assertThat(secrets.kept).as("the secrets that the storage keeps")
			.isEqualTo(Map.of(reference(STORED_WEBHOOK_ID), oldWebhookSecret, reference(secretId(1)), newApiKey));
		assertThat(secrets.stored).as("the secrets that core wrote").extracting(SecretReference::owner)
			.containsOnly(TENANT);
	}

	@Test
	void changeValuesGivesTheReadFormWithTheNextRevisionAndTheMaskForEachSecretWhenCoreKeepsTheChange() {
		aStoredConnector(OWNER, true);

		ValuesChangeResult result = service.changeValues(OWNER, CONNECTOR_KEY, REVISION,
				valuesBody("url", NEW_URL, "apiKey", secretValue()), true, false, null);

		assertThat(result).isEqualTo(new ValuesChangeResult.Changed(new ConnectorView(CONNECTOR_KEY, "Desk Prod", null,
				INVOKER_KEY, 30, true, ConnectorProxy.INHERIT, null, OWNER_USERNAME,
				Map.of("url", NEW_URL, "apiKey", MASK, "webhookSecret", MASK), List.of(), List.of(),
				TestResult.NOT_TESTED, SessionState.NONE, REVISION + 1)));
	}

	@Test
	void changeValuesKeepsTheSecretIdOfEachSecretThatStaysInTheUpdateWhenTheBodyNamesOnlyAPublicItem() {
		aStoredConnector(OWNER, true);

		service.changeValues(OWNER, CONNECTOR_KEY, REVISION, valuesBody("url", NEW_URL), true, false, null);

		assertThat(updates).as("the updates").singleElement().satisfies(update -> {
			assertThat(update.userId()).as("the sender of the update").isEqualTo(OWNER.userId());
			assertThat(update.key()).as("the connector key of the update").isEqualTo(CONNECTOR_KEY);
			assertThat(update.revision()).as("the revision number of the condition").isEqualTo(REVISION);
			assertThat(update.values()).as("the values of the update").containsExactlyInAnyOrder(
					new StoredValue("url", NEW_URL, null), new StoredValue("apiKey", null, STORED_API_KEY_ID),
					new StoredValue("webhookSecret", null, STORED_WEBHOOK_ID));
			assertThat(update.tlsCertificateCheck()).as("the TLS certificate check of the update").isTrue();
		});
		assertThat(secrets.writes).as("the writes").containsExactly(UPDATE);
		assertThat(secrets.kept).as("the secrets that the storage keeps").isEqualTo(Map
			.of(reference(STORED_API_KEY_ID), oldApiKey, reference(STORED_WEBHOOK_ID), oldWebhookSecret));
	}

	@Test
	void changeValuesDeletesTheSecretAndKeepsNoValueOfTheItemWhenTheBodyGivesNullForAnOptionalProtectedItem() {
		aStoredConnector(OWNER, true);

		ValuesChangeResult result = service.changeValues(OWNER, CONNECTOR_KEY, REVISION,
				valuesBody("webhookSecret", null), true, false, null);

		assertThat(result).as("the result").isInstanceOf(ValuesChangeResult.Changed.class);
		assertThat(updates).as("the updates").singleElement().satisfies(update -> assertThat(update.values())
			.as("the values of the update")
			.containsExactlyInAnyOrder(new StoredValue("url", STORED_URL, null),
					new StoredValue("apiKey", null, STORED_API_KEY_ID)));
		assertThat(secrets.writes).as("the writes in their order").containsExactly(UPDATE, deleteOf(STORED_WEBHOOK_ID));
		assertThat(secrets.kept).as("the secrets that the storage keeps")
			.isEqualTo(Map.of(reference(STORED_API_KEY_ID), oldApiKey));
	}

	/** The item {@code team} was public at the make, and the invoker protects it now. */
	@Test
	void changeValuesKeepsTheStoredTextAsANewSecretWhenTheItemIsProtectedNowAndTheBodyDoesNotNameIt() {
		List<InvokerItem> items = new ArrayList<>(ITEMS);
		items.add(new InvokerItem("team", ItemAccess.PROTECTED, false, null));
		List<StoredValue> stored = new ArrayList<>(storedValues());
		stored.add(new StoredValue("team", "blue", null));
		aStoredConnector(OWNER, connectorWith("Desk Prod", true, stored, REVISION), items);

		ValuesChangeResult result = service.changeValues(OWNER, CONNECTOR_KEY, REVISION, valuesBody("url", NEW_URL),
				true, false, null);

		assertThat(secrets.kept).as("the secrets that the storage keeps").containsEntry(reference(secretId(1)), "blue");
		assertThat(updates).as("the updates").singleElement().satisfies(update -> assertThat(update.values())
			.as("the values of the update")
			.containsExactlyInAnyOrder(new StoredValue("url", NEW_URL, null),
					new StoredValue("apiKey", null, STORED_API_KEY_ID),
					new StoredValue("webhookSecret", null, STORED_WEBHOOK_ID),
					new StoredValue("team", null, secretId(1))));
		assertThat(secrets.writes).as("the writes in their order").containsExactly(storeOf(1), UPDATE);
		assertThat(result).isInstanceOfSatisfying(ValuesChangeResult.Changed.class,
				changed -> assertThat(changed.connector().values()).as("the values of the read form")
					.containsEntry("team", MASK));
	}

	/**
	 * The invoker has no item {@code oldToken} now, and it marks {@code webhookSecret} as private. Neither item accepts
	 * a value, so core deletes their secrets after the update.
	 */
	@Test
	void changeValuesDeletesTheSecretOfEachItemThatTheInvokerNoLongerHasOrThatIsPrivateNowAfterTheUpdate() {
		List<InvokerItem> items = List.of(ITEMS.get(0), ITEMS.get(1),
				new InvokerItem("webhookSecret", ItemAccess.PRIVATE, false, null));
		List<StoredValue> stored = new ArrayList<>(storedValues());
		stored.add(new StoredValue("oldToken", null, STORED_OLD_TOKEN_ID));
		aStoredConnector(OWNER, connectorWith("Desk Prod", true, stored, REVISION), items);
		secrets.keep(reference(STORED_OLD_TOKEN_ID), secretValue());

		ValuesChangeResult result = service.changeValues(OWNER, CONNECTOR_KEY, REVISION, valuesBody("url", NEW_URL),
				true, false, null);

		assertThat(result).as("the result").isInstanceOf(ValuesChangeResult.Changed.class);
		assertThat(updates).as("the updates").singleElement().satisfies(update -> assertThat(update.values())
			.as("the values of the update")
			.containsExactlyInAnyOrder(new StoredValue("url", NEW_URL, null),
					new StoredValue("apiKey", null, STORED_API_KEY_ID)));
		assertThat(secrets.writes).as("the writes").hasSize(3).first().isEqualTo(UPDATE);
		assertThat(secrets.writes.subList(1, secrets.writes.size())).as("the writes after the update")
			.containsExactlyInAnyOrder(deleteOf(STORED_WEBHOOK_ID), deleteOf(STORED_OLD_TOKEN_ID));
		assertThat(secrets.kept).as("the secrets that the storage keeps")
			.isEqualTo(Map.of(reference(STORED_API_KEY_ID), oldApiKey));
	}

	/** The stored check is off already, so the change does not turn it off, and no public value changes. */
	@Test
	void changeValuesGivesChangedWithoutTheKeptCredentialsWhenTheTenantAdminLeavesTheCheckOffAndChangesNoPublicValue() {
		aStoredConnector(TENANT_ADMIN, false);

		ValuesChangeResult result = service.changeValues(TENANT_ADMIN, CONNECTOR_KEY, REVISION, valuesBody(), false,
				false, null);

		assertThat(result).as("the result").isInstanceOf(ValuesChangeResult.Changed.class);
		assertThat(secrets.writes).as("the writes").containsExactly(UPDATE);
	}

	/** The value rules come first: a change that breaks one gives no kept-credential error in the same result. */
	@Test
	void changeValuesGivesOnlyTheValueRuleErrorWhenTheTenantAdminSendsTheMaskAndAPublicChangeWithoutAKeptCredential() {
		aStoredConnector(TENANT_ADMIN, true);

		ValuesChangeResult result = service.changeValues(TENANT_ADMIN, CONNECTOR_KEY, REVISION,
				valuesBody("url", NEW_URL, "apiKey", MASK), true, false, null);

		assertThat(result).isEqualTo(
				new ValuesChangeResult.Invalid(List.of(new ValueError("apiKey", ValueProblem.MASK_VALUE))));
		assertThat(secrets.writes).as("the writes").isEmpty();
	}

	/** Another write changed the connector after the read: the read again finds the next revision number. */
	@Test
	void changeValuesDeletesItsNewSecretAndNoOldSecretAndGivesRevisionMismatchWhenTheUpdateMatchesNothing() {
		aStoredConnector(OWNER, true);
		given(connectors.findWithAccessByKey(OWNER.userId(), CONNECTOR_KEY)).willReturn(
				Optional.of(connectorWith("Desk Prod", true, storedValues(), REVISION)),
				Optional.of(connectorWith("Desk Prod", true, storedValues(), REVISION + 1)));
		updatesMatch(false);

		ValuesChangeResult result = service.changeValues(OWNER, CONNECTOR_KEY, REVISION,
				valuesBody("apiKey", secretValue()), true, false, null);

		assertThat(result).isEqualTo(new ValuesChangeResult.RevisionMismatch());
		assertThat(secrets.writes).as("the writes in their order")
			.containsExactly(storeOf(1), UPDATE, deleteOf(secretId(1)));
		assertThat(secrets.kept).as("the secrets that the storage keeps").isEqualTo(Map
			.of(reference(STORED_API_KEY_ID), oldApiKey, reference(STORED_WEBHOOK_ID), oldWebhookSecret));
	}

	/** The connector is gone, or no longer open to the sender, after the read. */
	@Test
	void changeValuesDeletesItsNewSecretAndGivesNotFoundWhenTheUpdateMatchesNothingAndTheReadAgainFindsNoConnector() {
		aStoredConnector(OWNER, true);
		given(connectors.findWithAccessByKey(OWNER.userId(), CONNECTOR_KEY)).willReturn(
				Optional.of(connectorWith("Desk Prod", true, storedValues(), REVISION)), Optional.empty());
		updatesMatch(false);

		ValuesChangeResult result = service.changeValues(OWNER, CONNECTOR_KEY, REVISION,
				valuesBody("apiKey", secretValue()), true, false, null);

		assertThat(result).isEqualTo(new ValuesChangeResult.NotFound());
		assertThat(secrets.writes).as("the writes in their order")
			.containsExactly(storeOf(1), UPDATE, deleteOf(secretId(1)));
		assertThat(secrets.kept).as("the secrets that the storage keeps").isEqualTo(Map
			.of(reference(STORED_API_KEY_ID), oldApiKey, reference(STORED_WEBHOOK_ID), oldWebhookSecret));
	}

	@Test
	void changeValuesDeletesTheSecretThatItWroteAndMakesNoUpdateWhenTheSecondSecretWriteFails() {
		aStoredConnector(OWNER, true);
		secrets.failingStore = 2;

		assertThatThrownBy(() -> service.changeValues(OWNER, CONNECTOR_KEY, REVISION,
				valuesBody("apiKey", secretValue(), "webhookSecret", secretValue()), true, false, null))
			.isExactlyInstanceOf(IllegalStateException.class)
			.hasMessage(SECRET_FAILURE);

		assertThat(secrets.writes).as("the writes in their order").containsExactly(storeOf(1), deleteOf(secretId(1)));
		assertThat(secrets.kept).as("the secrets that the storage keeps").isEqualTo(Map
			.of(reference(STORED_API_KEY_ID), oldApiKey, reference(STORED_WEBHOOK_ID), oldWebhookSecret));
		assertThat(secrets.plaintexts).as("the bytes that core gave to the secret storage, also for the failed write")
			.hasSize(2)
			.allSatisfy(bytes -> assertThat(bytes).as("the bytes of 1 value").isNotEmpty().containsOnly((byte) 0));
	}

	@Test
	void changeValuesZeroesTheBytesOfEachNewSecretAfterItsWrite() {
		aStoredConnector(OWNER, true);

		service.changeValues(OWNER, CONNECTOR_KEY, REVISION,
				valuesBody("apiKey", secretValue(), "webhookSecret", secretValue()), true, false, null);

		assertThat(secrets.plaintexts).as("the bytes that core gave to the secret storage")
			.hasSize(2)
			.allSatisfy(bytes -> assertThat(bytes).as("the bytes of 1 value").isNotEmpty().containsOnly((byte) 0));
	}

	/** The change is complete, and no connector names the 2 old secrets. */
	@Test
	void changeValuesGivesChangedAndWritesOneWarningWithTheKeyAndTheCountAndNoSecretIdWhenBothDeletesFail(
			CapturedOutput output) {
		aStoredConnector(OWNER, true);
		secrets.failingDeletes.addAll(Set.of(STORED_API_KEY_ID, STORED_WEBHOOK_ID));
		String newApiKey = secretValue();
		String newWebhookSecret = secretValue();

		ValuesChangeResult result = service.changeValues(OWNER, CONNECTOR_KEY, REVISION,
				valuesBody("apiKey", newApiKey, "webhookSecret", newWebhookSecret), true, false, null);

		assertThat(result).as("the result").isInstanceOf(ValuesChangeResult.Changed.class);
		assertThat(warningsWithTheKey(output)).as("the warnings with the connector key").singleElement()
			.satisfies(line -> assertThat(line.replace(CONNECTOR_KEY, "")).as("the warning without the connector key")
				.containsPattern("\\b2\\b")
				.doesNotContain(STORED_API_KEY_ID)
				.doesNotContain(STORED_WEBHOOK_ID)
				.doesNotContain(secretId(1))
				.doesNotContain(secretId(2)));
		assertThat(output.getAll()).as("the log").doesNotContain(newApiKey).doesNotContain(newWebhookSecret)
			.doesNotContain(oldApiKey).doesNotContain(oldWebhookSecret);
	}

	@Test
	void changeValuesDeletesTheOtherReplacedSecretAndCountsOnlyTheFailedDeleteWhenOneDeleteFails(
			CapturedOutput output) {
		aStoredConnector(OWNER, true);
		secrets.failingDeletes.add(STORED_API_KEY_ID);

		ValuesChangeResult result = service.changeValues(OWNER, CONNECTOR_KEY, REVISION,
				valuesBody("apiKey", secretValue(), "webhookSecret", secretValue()), true, false, null);

		assertThat(result).as("the result").isInstanceOf(ValuesChangeResult.Changed.class);
		assertThat(secrets.kept).as("the secrets that the storage keeps")
			.containsOnlyKeys(reference(STORED_API_KEY_ID), reference(secretId(1)), reference(secretId(2)));
		assertThat(warningsWithTheKey(output)).as("the warnings with the connector key").singleElement()
			.satisfies(line -> assertThat(line.replace(CONNECTOR_KEY, "")).as("the warning without the connector key")
				.containsPattern("\\b1\\b")
				.doesNotContain(STORED_API_KEY_ID));
	}

	/** The tenant admin gives each kept credential again, so core keeps the change. */
	@Test
	void changeValuesWritesOneWarningWithTheKeyTheNameTheOwnerAndTheSenderWhenTheTenantAdminTurnsTheCheckOff(
			CapturedOutput output) {
		aStoredConnector(TENANT_ADMIN, true);

		ValuesChangeResult result = service.changeValues(TENANT_ADMIN, CONNECTOR_KEY, REVISION,
				valuesBody("apiKey", secretValue(), "webhookSecret", null), false, false, null);

		assertThat(result).isInstanceOfSatisfying(ValuesChangeResult.Changed.class,
				changed -> assertThat(changed.connector().tlsCertificateCheck()).as("the TLS certificate check")
					.isFalse());
		assertThat(updates).as("the updates").singleElement()
			.satisfies(update -> assertThat(update.tlsCertificateCheck()).as("the TLS certificate check of the update")
				.isFalse());
		assertThat(warningsWithTheKey(output)).as("the warnings with the connector key").singleElement()
			.satisfies(line -> assertThat(line).contains("\"Desk Prod\"")
				.contains(OWNER_USERNAME)
				.contains(ADMIN_USERNAME)
				.containsIgnoringCase("TLS"));
	}

	@Test
	void changeValuesWritesNoTlsWarningWhenTheStoredTlsCertificateCheckIsAlreadyOff(CapturedOutput output) {
		aStoredConnector(OWNER, false);

		ValuesChangeResult result = service.changeValues(OWNER, CONNECTOR_KEY, REVISION, valuesBody("url", NEW_URL),
				false, false, null);

		assertThat(result).as("the result").isInstanceOf(ValuesChangeResult.Changed.class);
		assertThat(warningsWithTheKey(output)).as("the warnings with the connector key").isEmpty();
	}

	@Test
	void changeValuesWritesNoTlsWarningWhenAValueRuleRefusesAChangeThatTurnsTheCheckOff(CapturedOutput output) {
		aStoredConnector(OWNER, true);

		ValuesChangeResult result = service.changeValues(OWNER, CONNECTOR_KEY, REVISION, valuesBody("apiKey", MASK),
				false, false, null);

		assertThat(result).as("the result").isInstanceOf(ValuesChangeResult.Invalid.class);
		assertThat(warningsWithTheKey(output)).as("the warnings with the connector key").isEmpty();
	}

	@Test
	void changeValuesWritesNoTlsWarningWhenTheUpdateOfAChangeThatTurnsTheCheckOffMatchesNothing(
			CapturedOutput output) {
		aStoredConnector(OWNER, true);
		given(connectors.findWithAccessByKey(OWNER.userId(), CONNECTOR_KEY)).willReturn(
				Optional.of(connectorWith("Desk Prod", true, storedValues(), REVISION)),
				Optional.of(connectorWith("Desk Prod", true, storedValues(), REVISION + 1)));
		updatesMatch(false);

		ValuesChangeResult result = service.changeValues(OWNER, CONNECTOR_KEY, REVISION, valuesBody("url", NEW_URL),
				false, false, null);

		assertThat(result).isEqualTo(new ValuesChangeResult.RevisionMismatch());
		assertThat(warningsWithTheKey(output)).as("the warnings with the connector key").isEmpty();
	}

	/**
	 * A bidi control can show the text of a log line in reverse order, a quote can end the quotes of the name early,
	 * and a line feed can start a false log line. The warning shows {@code ?} in place of each of them.
	 */
	@Test
	void changeValuesWritesTheTlsWarningWithoutAControlCharacterWhenTheNameAndTheUsernameOfTheSenderHaveOne(
			CapturedOutput output) {
		aStoredConnector(TENANT_ADMIN, connectorWith("Desk ‮\"x", true, storedValues(), REVISION), ITEMS);
		given(users.usernamesOf(any()))
			.willReturn(Map.of(OWNER.userId(), OWNER_USERNAME, TENANT_ADMIN.userId(), "carol\nWARN fake"));

		service.changeValues(TENANT_ADMIN, CONNECTOR_KEY, REVISION,
				valuesBody("apiKey", secretValue(), "webhookSecret", null), false, false, null);

		assertThat(warningsWithTheKey(output)).as("the warnings with the connector key").singleElement()
			.satisfies(line -> assertThat(line).contains("\"Desk ??x\"")
				.contains("carol?WARN fake")
				.doesNotContain("‮"));
	}

	@Test
	void changeValuesGivesInvalidWithAKeptCredentialErrorForEachSecretAndWritesNothingWhenTheTenantAdminGivesNone() {
		aStoredConnector(TENANT_ADMIN, true);

		ValuesChangeResult result = service.changeValues(TENANT_ADMIN, CONNECTOR_KEY, REVISION,
				valuesBody("url", NEW_URL), true, false, null);

		assertThat(result).isEqualTo(new ValuesChangeResult.Invalid(
				List.of(new ValueError("apiKey", ValueProblem.KEPT_CREDENTIAL),
						new ValueError("webhookSecret", ValueProblem.KEPT_CREDENTIAL))));
		assertThat(secrets.writes).as("the writes").isEmpty();
	}

	@Test
	void changeValuesGivesTheReadFormWithTheOwnerWhenTheTenantAdminGivesEachKeptCredentialAgain() {
		aStoredConnector(TENANT_ADMIN, true);
		String newApiKey = secretValue();

		ValuesChangeResult result = service.changeValues(TENANT_ADMIN, CONNECTOR_KEY, REVISION,
				valuesBody("url", NEW_URL, "apiKey", newApiKey, "webhookSecret", null), true, false, null);

		assertThat(result).isEqualTo(new ValuesChangeResult.Changed(new ConnectorView(CONNECTOR_KEY, "Desk Prod", null,
				INVOKER_KEY, 30, true, ConnectorProxy.INHERIT, null, OWNER_USERNAME,
				Map.of("url", NEW_URL, "apiKey", MASK), List.of(), List.of(), TestResult.NOT_TESTED, SessionState.NONE,
				REVISION + 1)));
		assertThat(secrets.kept).as("the secrets that the storage keeps")
			.isEqualTo(Map.of(reference(secretId(1)), newApiKey));
		assertThat(updates).as("the updates").singleElement()
			.satisfies(update -> assertThat(update.userId()).as("the sender of the update")
				.isEqualTo(TENANT_ADMIN.userId()));
	}

	/** The owner controls the credentials, so it gives none again. */
	@Test
	void changeValuesGivesChangedWhenTheOwnerChangesAPublicValueAndTurnsTheCheckOffWithoutTheKeptCredentials() {
		aStoredConnector(OWNER, true);

		ValuesChangeResult result = service.changeValues(OWNER, CONNECTOR_KEY, REVISION, valuesBody("url", NEW_URL),
				false, false, null);

		assertThat(result).as("the result").isInstanceOf(ValuesChangeResult.Changed.class);
		assertThat(secrets.writes).as("the writes").containsExactly(UPDATE);
	}

	/** No connector of the current tenant has the key, or the sender has no access level on it. */
	@Test
	void changeValuesGivesNotFoundAndWritesNothingWhenTheReadFindsNoConnectorForTheSender() {
		aStoredConnector(OWNER, true);
		given(connectors.findWithAccessByKey(OWNER.userId(), CONNECTOR_KEY)).willReturn(Optional.empty());

		ValuesChangeResult result = service.changeValues(OWNER, CONNECTOR_KEY, REVISION,
				valuesBody("apiKey", secretValue()), true, false, null);

		assertThat(result).isEqualTo(new ValuesChangeResult.NotFound());
		assertThat(secrets.writes).as("the writes").isEmpty();
	}

	@Test
	void changeValuesThrowsResourceAccessDeniedAndWritesNothingWhenTheAccessLevelOfTheSenderIsBelowEdit() {
		aStoredConnector(OWNER, true);
		given(access.require(eq(OWNER.userId()), any(), eq(AccessLevel.EDIT)))
			.willThrow(new ResourceAccessDeniedException());

		assertThatThrownBy(() -> service.changeValues(OWNER, CONNECTOR_KEY, REVISION,
				valuesBody("apiKey", secretValue()), true, false, null))
			.isExactlyInstanceOf(ResourceAccessDeniedException.class);

		assertThat(secrets.writes).as("the writes").isEmpty();
	}

	@Test
	void changeValuesGivesRevisionMismatchAndWritesNothingWhenTheStoredRevisionIsAnother() {
		aStoredConnector(OWNER, true);

		ValuesChangeResult result = service.changeValues(OWNER, CONNECTOR_KEY, REVISION - 1,
				valuesBody("apiKey", secretValue()), true, false, null);

		assertThat(result).isEqualTo(new ValuesChangeResult.RevisionMismatch());
		assertThat(secrets.writes).as("the writes").isEmpty();
	}

	@Test
	void changeValuesGivesInvokerNotFoundWithTheInvokerKeyAndWritesNothingWhenTheSenderHasNoViewOnTheInvoker() {
		aStoredConnector(OWNER, true);
		given(invokerItems.partsForView(OWNER, INVOKER_KEY)).willReturn(Optional.empty());

		ValuesChangeResult result = service.changeValues(OWNER, CONNECTOR_KEY, REVISION,
				valuesBody("apiKey", secretValue()), true, false, null);

		assertThat(result).isEqualTo(new ValuesChangeResult.InvokerNotFound(INVOKER_KEY));
		assertThat(secrets.writes).as("the writes").isEmpty();
	}

	@Test
	void changeValuesGivesInvalidWithTheItemErrorsAndWritesNothingWhenValuesBreakTheValueRules() {
		aStoredConnector(OWNER, true);

		ValuesChangeResult result = service.changeValues(OWNER, CONNECTOR_KEY, REVISION,
				valuesBody("apiKey", MASK, "region", "eu", "webhookSecret", secretValue()), true, false, null);

		assertThat(result).isEqualTo(
				new ValuesChangeResult.Invalid(List.of(new ValueError("apiKey", ValueProblem.MASK_VALUE),
						new ValueError("region", ValueProblem.UNKNOWN_ITEM))));
		assertThat(secrets.writes).as("the writes").isEmpty();
	}

	@Test
	void deleteDeletesTheConnectorDocumentBeforeEachOfItsSecretsWhenTheOwnerDeletesAConnectorWithTwoSecrets() {
		aStoredConnectorToDelete(OWNER);

		boolean deleted = service.delete(OWNER, CONNECTOR_KEY);

		assertThat(deleted).as("the result of the delete").isTrue();
		assertThat(secrets.writes).as("the writes").hasSize(3).first().isEqualTo(documentDeleteOf(CONNECTOR_KEY));
		assertThat(secrets.writes.subList(1, secrets.writes.size())).as("the writes after the delete of the document")
			.containsExactlyInAnyOrder(deleteOf(STORED_API_KEY_ID), deleteOf(STORED_WEBHOOK_ID));
		assertThat(secrets.kept).as("the secrets that the storage keeps").isEmpty();
	}

	/** The connector document is gone, and no connector names the secret that stays. */
	@Test
	void deleteGivesTrueAndDeletesTheOtherSecretAndCountsOnlyTheFailedDeleteWhenOneSecretDeleteFails(
			CapturedOutput output) {
		aStoredConnectorToDelete(OWNER);
		secrets.failingDeletes.add(STORED_API_KEY_ID);

		boolean deleted = service.delete(OWNER, CONNECTOR_KEY);

		assertThat(deleted).as("the result of the delete").isTrue();
		assertThat(secrets.writes).as("the writes").first().isEqualTo(documentDeleteOf(CONNECTOR_KEY));
		assertThat(secrets.kept).as("the secrets that the storage keeps").containsOnlyKeys(reference(STORED_API_KEY_ID));
		assertThat(warningsWithTheKey(output)).as("the warnings with the connector key").singleElement()
			.satisfies(line -> assertThat(line.replace(CONNECTOR_KEY, "")).as("the warning without the connector key")
				.containsPattern("\\b1\\b")
				.doesNotContain(STORED_API_KEY_ID)
				.doesNotContain(STORED_WEBHOOK_ID));
	}

	@Test
	void deleteGivesTrueAndWritesOneWarningWithTheKeyAndTheCountAndNoSecretIdWhenBothSecretDeletesFail(
			CapturedOutput output) {
		aStoredConnectorToDelete(OWNER);
		secrets.failingDeletes.addAll(Set.of(STORED_API_KEY_ID, STORED_WEBHOOK_ID));

		boolean deleted = service.delete(OWNER, CONNECTOR_KEY);

		assertThat(deleted).as("the result of the delete").isTrue();
		assertThat(warningsWithTheKey(output)).as("the warnings with the connector key").singleElement()
			.satisfies(line -> assertThat(line.replace(CONNECTOR_KEY, "")).as("the warning without the connector key")
				.containsPattern("\\b2\\b")
				.doesNotContain(STORED_API_KEY_ID)
				.doesNotContain(STORED_WEBHOOK_ID));
		assertThat(output.getAll()).as("the log").doesNotContain(STORED_API_KEY_ID).doesNotContain(STORED_WEBHOOK_ID)
			.doesNotContain(oldApiKey).doesNotContain(oldWebhookSecret);
	}

	/** Another request deletes the connector, or takes the access away, after the examination of the sender. */
	@Test
	void deleteGivesFalseAndDeletesNoSecretWhenTheConnectorIsGoneAtTheDelete() {
		aStoredConnectorToDelete(OWNER);
		given(connectors.findWithAccessByKey(OWNER.userId(), CONNECTOR_KEY)).willReturn(Optional.empty());
		willAnswer(call -> Optional.empty()).given(connectors).deleteWithAccessByKey(OWNER.userId(), CONNECTOR_KEY);

		assertThat(service.delete(OWNER, CONNECTOR_KEY)).as("the result of the delete").isFalse();

		assertThat(secrets.writes).as("the writes").isEmpty();
	}

	/** No connector of the current tenant has the key, or the sender has no access level on it. */
	@Test
	void deleteGivesFalseAndDeletesNoSecretWhenNoConnectorOfTheTenantHasTheKeyForTheSender() {
		secrets.keep(reference(STORED_API_KEY_ID), oldApiKey);
		given(connectors.findWithAccessByKey(OWNER.userId(), CONNECTOR_KEY)).willReturn(Optional.empty());
		given(connectors.deleteWithAccessByKey(OWNER.userId(), CONNECTOR_KEY)).willReturn(Optional.empty());

		boolean deleted = service.delete(OWNER, CONNECTOR_KEY);

		assertThat(deleted).as("the result of the delete").isFalse();
		assertThat(secrets.writes).as("the writes").isEmpty();
		assertThat(secrets.kept).as("the secrets that the storage keeps").containsOnlyKeys(reference(STORED_API_KEY_ID));
	}

	/** The delete carries the access condition with the level delete, so the database deletes nothing either. */
	@Test
	void deleteThrowsResourceAccessDeniedWithoutAKeyAndDeletesNothingWhenTheAccessLevelOfTheSenderIsBelowDelete() {
		secrets.keep(reference(STORED_API_KEY_ID), oldApiKey);
		secrets.keep(reference(STORED_WEBHOOK_ID), oldWebhookSecret);
		given(connectors.findWithAccessByKey(OWNER.userId(), CONNECTOR_KEY))
			.willReturn(Optional.of(connectorWith("Desk Prod", true, storedValues(), REVISION)));
		given(access.require(eq(OWNER.userId()), any(), eq(AccessLevel.DELETE)))
			.willThrow(new ResourceAccessDeniedException());
		given(access.levelOf(eq(OWNER.userId()), any())).willReturn(Optional.of(AccessLevel.EDIT));
		given(connectors.deleteWithAccessByKey(OWNER.userId(), CONNECTOR_KEY)).willReturn(Optional.empty());

		assertThatThrownBy(() -> service.delete(OWNER, CONNECTOR_KEY))
			.isExactlyInstanceOf(ResourceAccessDeniedException.class)
			.satisfies(refusal -> assertThat(((ResourceAccessDeniedException) refusal).keys()).as("the refused keys")
				.isEmpty());

		assertThat(secrets.writes).as("the writes").isEmpty();
		assertThat(secrets.kept).as("the secrets that the storage keeps")
			.containsOnlyKeys(reference(STORED_API_KEY_ID), reference(STORED_WEBHOOK_ID));
	}

	/** Core examines each key before the first delete. */
	@Test
	void deleteManyGivesTheUnknownKeyAndDeletesNoConnectorAndNoSecretWhenTheListHasAKeyWithoutAConnector() {
		twoStoredConnectorsToDelete();

		List<String> unknown = service.deleteMany(OWNER, List.of(CONNECTOR_KEY, UNKNOWN_KEY, SECOND_KEY));

		assertThat(unknown).as("the unknown keys").containsExactly(UNKNOWN_KEY);
		assertThat(secrets.writes).as("the writes").isEmpty();
		assertThat(secrets.kept).as("the secrets that the storage keeps").containsOnlyKeys(reference(STORED_API_KEY_ID),
				reference(STORED_WEBHOOK_ID), reference(SECOND_API_KEY_ID), reference(SECOND_WEBHOOK_ID));
	}

	/** A connector key that the list names 2 times counts 1 time. */
	@Test
	void deleteManyDeletesTheConnectorAndEachOfItsSecretsOneTimeWhenTheListNamesTheKeyTwoTimes() {
		twoStoredConnectorsToDelete();

		List<String> unknown = service.deleteMany(OWNER, List.of(CONNECTOR_KEY, CONNECTOR_KEY));

		assertThat(unknown).as("the unknown keys").isEmpty();
		assertThat(secrets.writes).as("the writes").hasSize(3).first().isEqualTo(documentDeleteOf(CONNECTOR_KEY));
		assertThat(secrets.writes.subList(1, secrets.writes.size())).as("the writes after the delete of the document")
			.containsExactlyInAnyOrder(deleteOf(STORED_API_KEY_ID), deleteOf(STORED_WEBHOOK_ID));
		assertThat(secrets.kept).as("the secrets that the storage keeps")
			.containsOnlyKeys(reference(SECOND_API_KEY_ID), reference(SECOND_WEBHOOK_ID));
	}

	/** The access control gives the sender the access level edit on the connector of the other owner. */
	@Test
	void deleteManyThrowsResourceAccessDeniedThatNamesTheKeyAndDeletesNothingWhenTheAccessLevelOnOneConnectorIsBelowDelete() {
		twoStoredConnectorsToDelete();
		theSenderHasEditOnTheSecondConnector();

		assertThatThrownBy(() -> service.deleteMany(OWNER, List.of(CONNECTOR_KEY, SECOND_KEY)))
			.isExactlyInstanceOf(ResourceAccessDeniedException.class)
			.satisfies(refusal -> assertThat(((ResourceAccessDeniedException) refusal).keys()).as("the refused keys")
				.containsExactly(SECOND_KEY));

		assertThat(secrets.writes).as("the writes").isEmpty();
		assertThat(secrets.kept).as("the secrets that the storage keeps").containsOnlyKeys(reference(STORED_API_KEY_ID),
				reference(STORED_WEBHOOK_ID), reference(SECOND_API_KEY_ID), reference(SECOND_WEBHOOK_ID));
	}

	/** The 404 of an unknown key comes before the 403 of an access level that is too low. */
	@Test
	void deleteManyGivesTheUnknownKeyAndDeletesNothingWhenTheListHasAnUnknownKeyAndAConnectorBelowDelete() {
		twoStoredConnectorsToDelete();
		theSenderHasEditOnTheSecondConnector();

		List<String> unknown = service.deleteMany(OWNER, List.of(SECOND_KEY, UNKNOWN_KEY));

		assertThat(unknown).as("the unknown keys").containsExactly(UNKNOWN_KEY);
		assertThat(secrets.writes).as("the writes").isEmpty();
	}

	@Test
	void deleteManyDeletesEachConnectorDocumentBeforeTheSecretsOfThatDocumentWhenTheSenderDeletesTwoConnectors() {
		twoStoredConnectorsToDelete();

		List<String> unknown = service.deleteMany(OWNER, List.of(CONNECTOR_KEY, SECOND_KEY));

		assertThat(unknown).as("the unknown keys").isEmpty();
		assertThat(secrets.writes).as("the writes").containsExactlyInAnyOrder(documentDeleteOf(CONNECTOR_KEY),
				documentDeleteOf(SECOND_KEY), deleteOf(STORED_API_KEY_ID), deleteOf(STORED_WEBHOOK_ID),
				deleteOf(SECOND_API_KEY_ID), deleteOf(SECOND_WEBHOOK_ID));
		assertDeletedBefore(documentDeleteOf(CONNECTOR_KEY), deleteOf(STORED_API_KEY_ID), deleteOf(STORED_WEBHOOK_ID));
		assertDeletedBefore(documentDeleteOf(SECOND_KEY), deleteOf(SECOND_API_KEY_ID), deleteOf(SECOND_WEBHOOK_ID));
		assertThat(secrets.kept).as("the secrets that the storage keeps").isEmpty();
	}

	/** The connector documents are gone, and no connector names the secret that stays. */
	@Test
	void deleteManyGivesNoUnknownKeyAndWritesOneWarningWithTheKeyAndTheCountAndNoSecretIdWhenOneSecretDeleteFails(
			CapturedOutput output) {
		twoStoredConnectorsToDelete();
		secrets.failingDeletes.add(STORED_API_KEY_ID);

		List<String> unknown = service.deleteMany(OWNER, List.of(CONNECTOR_KEY, SECOND_KEY));

		assertThat(unknown).as("the unknown keys").isEmpty();
		assertThat(secrets.kept).as("the secrets that the storage keeps").containsOnlyKeys(reference(STORED_API_KEY_ID));
		assertThat(warningsWith(output, CONNECTOR_KEY)).as("the warnings with the key of the first connector")
			.singleElement()
			.satisfies(line -> assertThat(line.replace(CONNECTOR_KEY, "")).as("the warning without the connector key")
				.containsPattern("\\b1\\b")
				.doesNotContain(STORED_API_KEY_ID)
				.doesNotContain(STORED_WEBHOOK_ID));
		assertThat(warningsWith(output, SECOND_KEY)).as("the warnings with the key of the second connector").isEmpty();
		assertThat(output.getAll()).as("the log").doesNotContain(STORED_API_KEY_ID);
	}

	@Test
	void readForTestEndsInAShortTimeWhenManyAddressesHaveOneHashCode() {
		List<String> addresses = HashCodes.hostsWithOneHashCode(131_072)
			.map(host -> "https://" + host + ".example.com:443")
			.toList();
		given(connectors.findWithAccessByKey(OWNER.userId(), CONNECTOR_KEY)).willReturn(Optional
			.of(new ConnectorDocument(CONNECTOR_KEY, TENANT.value(), OWNER.userId(), "Desk Prod", "desk prod", null,
					INVOKER_KEY, 30, true, null, List.of(), addresses, null, List.of(), REVISION)));
		given(access.require(eq(OWNER.userId()), any(), eq(AccessLevel.EXECUTE)))
			.willReturn(Optional.of(AccessLevel.ADMIN));

		Optional<ConnectorForTest> found = assertTimeoutPreemptively(Duration.ofSeconds(5),
				() -> service.readForTest(OWNER, CONNECTOR_KEY));

		assertThat(found).hasValueSatisfying(
				connector -> assertThat(connector.addresses()).as("the addresses").isEqualTo(new HashSet<>(addresses)));
	}

	/**
	 * The stored connector {@value #CONNECTOR_KEY} of the owner and the stored connector {@value #SECOND_KEY} of the
	 * OpenCelium user {@value #SECOND_OWNER_ID}, each with the 2 protected values in the secret storage, for a delete of
	 * a list by the owner. The read of the connectors of a list gives the summary of each of the 2 among the keys, the
	 * access control gives the sender the access level admin on each, and the delete of each connector document gives
	 * that stored connector and is 1 recorded write.
	 */
	private void twoStoredConnectorsToDelete() {
		ConnectorDocument first = connectorWith("Desk Prod", true, storedValues(), REVISION);
		ConnectorDocument second = new ConnectorDocument(SECOND_KEY, TENANT.value(), SECOND_OWNER_ID, "Desk Test",
				"desk test", null, INVOKER_KEY, 30, true, null,
				List.of(new StoredValue("apiKey", null, SECOND_API_KEY_ID),
						new StoredValue("webhookSecret", null, SECOND_WEBHOOK_ID)),
				List.of(), null, List.of(), REVISION);
		secrets.keep(reference(STORED_API_KEY_ID), oldApiKey);
		secrets.keep(reference(STORED_WEBHOOK_ID), oldWebhookSecret);
		secrets.keep(reference(SECOND_API_KEY_ID), secretValue());
		secrets.keep(reference(SECOND_WEBHOOK_ID), secretValue());
		Map<String, ConnectorDocument> stored = Map.of(CONNECTOR_KEY, first, SECOND_KEY, second);
		willAnswer(call -> call.<Collection<String>>getArgument(1).stream()
			.distinct()
			.filter(stored::containsKey)
			.map(key -> summaryOf(stored.get(key)))
			.toList()).given(connectors).findSummariesWithAccessByKeys(eq(OWNER.userId()), any());
		given(access.levelOf(eq(OWNER.userId()), any())).willReturn(Optional.of(AccessLevel.ADMIN));
		given(access.require(eq(OWNER.userId()), any(), eq(AccessLevel.DELETE)))
			.willReturn(Optional.of(AccessLevel.ADMIN));
		stored.forEach((key, connector) -> {
			given(connectors.findWithAccessByKey(OWNER.userId(), key)).willReturn(Optional.of(connector));
			willAnswer(call -> {
				secrets.writes.add(documentDeleteOf(key));
				return Optional.of(connector);
			}).given(connectors).deleteWithAccessByKey(OWNER.userId(), key);
		});
	}

	/**
	 * The access control gives the sender the access level edit on the connector {@value #SECOND_KEY}. The conditional
	 * delete of that connector carries the level delete, so the database deletes nothing.
	 */
	private void theSenderHasEditOnTheSecondConnector() {
		AccessRule secondRule = new AccessRule(SECOND_OWNER_ID, List.of());
		given(access.levelOf(OWNER.userId(), secondRule)).willReturn(Optional.of(AccessLevel.EDIT));
		given(access.require(OWNER.userId(), secondRule, AccessLevel.DELETE))
			.willThrow(new ResourceAccessDeniedException());
		// The stub form that does not call the mock, so the earlier answer records no delete.
		willAnswer(call -> Optional.empty()).given(connectors).deleteWithAccessByKey(OWNER.userId(), SECOND_KEY);
	}

	/** The summary of a stored connector without ACL entries, as the read of the connectors of a list gives it. */
	private static ConnectorSummary summaryOf(ConnectorDocument stored) {
		return new ConnectorSummary(stored.id(), stored.name(), stored.nameKey(), stored.description(),
				stored.invoker(), new AccessRule(stored.owner(), List.of()), List.of(), null);
	}

	/** Each later write is in the recorded writes after the first one. */
	private void assertDeletedBefore(String first, String... later) {
		int position = secrets.writes.indexOf(first);
		for (String write : later) {
			assertThat(secrets.writes.indexOf(write)).as("the position of %s after %s", write, first)
				.isGreaterThan(position);
		}
	}

	/**
	 * The stored connector of the owner with the public value of {@code url} and the 2 protected values in the secret
	 * storage, for a delete by the sender. The access control gives the sender the access level admin, and the delete of
	 * the connector document gives the stored connector and is 1 recorded write, before the secret deletes after it.
	 */
	private void aStoredConnectorToDelete(UserPrincipal sender) {
		ConnectorDocument stored = connectorWith("Desk Prod", true, storedValues(), REVISION);
		secrets.keep(reference(STORED_API_KEY_ID), oldApiKey);
		secrets.keep(reference(STORED_WEBHOOK_ID), oldWebhookSecret);
		given(connectors.findWithAccessByKey(sender.userId(), CONNECTOR_KEY)).willReturn(Optional.of(stored));
		given(connectors.findOwnerForDelete(sender.userId(), CONNECTOR_KEY)).willReturn(Optional.of(stored.owner()));
		given(access.require(eq(sender.userId()), any(), eq(AccessLevel.DELETE)))
			.willReturn(Optional.of(AccessLevel.ADMIN));
		given(access.levelOf(eq(sender.userId()), any())).willReturn(Optional.of(AccessLevel.ADMIN));
		willAnswer(call -> {
			secrets.writes.add(documentDeleteOf(CONNECTOR_KEY));
			return Optional.of(stored);
		}).given(connectors).deleteWithAccessByKey(sender.userId(), CONNECTOR_KEY);
	}

	/**
	 * The stored connector of the owner with the revision number {@value #REVISION}, the public value of {@code url}
	 * and the 2 protected values in the secret storage, and the items of the invoker for the sender. The access control
	 * gives the sender the access level admin, and each update matches.
	 */
	private void aStoredConnector(UserPrincipal sender, boolean tlsCertificateCheck) {
		aStoredConnector(sender, connectorWith("Desk Prod", tlsCertificateCheck, storedValues(), REVISION), ITEMS);
	}

	/**
	 * The stored connector for the sender with the items of its invoker. The secret storage holds the 2 stored secrets,
	 * the access control gives the sender the access level admin, and each update matches.
	 */
	private void aStoredConnector(UserPrincipal sender, ConnectorDocument stored, List<InvokerItem> items) {
		secrets.keep(reference(STORED_API_KEY_ID), oldApiKey);
		secrets.keep(reference(STORED_WEBHOOK_ID), oldWebhookSecret);
		given(connectors.findWithAccessByKey(sender.userId(), CONNECTOR_KEY)).willReturn(Optional.of(stored));
		given(access.require(eq(sender.userId()), any(), eq(AccessLevel.EDIT)))
			.willReturn(Optional.of(AccessLevel.ADMIN));
		given(invokerItems.partsForView(sender, INVOKER_KEY))
			.willReturn(Optional.of(new InvokerParts(items, List.of())));
		given(invokerItems.itemsForConnectorRead(INVOKER_KEY)).willReturn(items.stream()
			.map(item -> new InvokerItem(item.name(), item.access(), item.required(), null))
			.toList());
		updatesMatch(true);
	}

	/**
	 * Each conditional update of the values is 1 recorded write, after the secret writes before it. An update that
	 * matches gives the connector as it was before it: the stored connector without a connector session.
	 */
	private void updatesMatch(boolean matches) {
		willAnswer(call -> {
			secrets.writes.add(UPDATE);
			updates.add(new Update(call.getArgument(0), call.getArgument(1), call.<Long>getArgument(2),
					call.<List<StoredValue>>getArgument(3), call.<Boolean>getArgument(4)));
			return matches ? Optional.of(storedConnector(REVISION)) : Optional.empty();
		}).given(connectors).updateValues(any(), any(), anyLong(), any(), anyBoolean(), any(), any(), any(),
				anyBoolean());
	}

	/** The public value of {@code url} and the 2 protected values in the secret storage. */
	private static List<StoredValue> storedValues() {
		return List.of(new StoredValue("url", STORED_URL, null), new StoredValue("apiKey", null, STORED_API_KEY_ID),
				new StoredValue("webhookSecret", null, STORED_WEBHOOK_ID));
	}

	/** A stored connector of the owner without a description and without ACL entries. */
	private static ConnectorDocument connectorWith(String name, boolean tlsCertificateCheck, List<StoredValue> values,
			long revision) {
		return new ConnectorDocument(CONNECTOR_KEY, TENANT.value(), OWNER.userId(), name,
				ConnectorDocument.nameKeyOf(name), null, INVOKER_KEY, 30, tlsCertificateCheck, null, values, List.of(), null,
				List.of(), revision);
	}

	/**
	 * @param namesAndValues pairs of an item name and its value as the JSON form gives it; a value can be {@code null}
	 * @return the field {@code values} of a change in the order of the pairs
	 */
	private static Map<String, Object> valuesBody(Object... namesAndValues) {
		Map<String, Object> values = new LinkedHashMap<>();
		for (int i = 0; i < namesAndValues.length; i += 2) {
			values.put((String) namesAndValues[i], namesAndValues[i + 1]);
		}
		return values;
	}

	/** The warnings of the log with the connector key. */
	private static List<String> warningsWithTheKey(CapturedOutput output) {
		return warningsWith(output, CONNECTOR_KEY);
	}

	/** The warnings of the log with the key. */
	private static List<String> warningsWith(CapturedOutput output, String key) {
		return output.getAll().lines().filter(line -> line.contains(key) && line.contains(" WARN ")).toList();
	}

	private static SecretReference reference(String secretId) {
		return new SecretReference(TENANT, secretId);
	}

	/** @return the secret ID that the secret storage gives to the secret write with the number, from 1 */
	private static String secretId(int write) {
		return "secret-" + write;
	}

	/** @return the recorded write of the secret write with the number, from 1 */
	private static String storeOf(int write) {
		return "store " + secretId(write);
	}

	/** @return the recorded delete of the secret */
	private static String deleteOf(String secretId) {
		return "delete " + secretId;
	}

	/** @return the recorded delete of the connector document with the key */
	private static String documentDeleteOf(String key) {
		return "delete the connector " + key;
	}

	/**
	 * 1 conditional update of the values, as the repository got it.
	 *
	 * @param userId              the ID of the sender, for the access condition
	 * @param key                 the connector key
	 * @param revision            the revision number of the condition
	 * @param values              the values after the change
	 * @param tlsCertificateCheck the TLS certificate check after the change
	 */
	private record Update(String userId, String key, long revision, List<StoredValue> values,
			boolean tlsCertificateCheck) {

	}

	/** The connector with a connector session of 2 kept values, whose secrets are {@code SESSION_*_ID}. */
	private static ConnectorDocument withSession(ConnectorDocument connector) {
		Instant end = Instant.parse("2026-12-17T11:00:00Z");
		ConnectorDocument.StoredSession session = new ConnectorDocument.StoredSession(5, List.of(),
				List.of(new ConnectorDocument.StoredKept("accessToken", SESSION_TOKEN_ID, end),
						new ConnectorDocument.StoredKept("sessionId", SESSION_ID_ID, end)));
		return new ConnectorDocument(connector.id(), connector.tenantId(), connector.owner(), connector.name(),
				connector.nameKey(), connector.description(), connector.invoker(), connector.timeoutSeconds(),
				connector.tlsCertificateCheck(), connector.proxy(), connector.values(), connector.addresses(),
				connector.test(), session, connector.acl(), connector.revision());
	}

	/** A stored connector of the owner without values and without ACL entries. */
	private static ConnectorDocument storedConnector(long revision) {
		return new ConnectorDocument(CONNECTOR_KEY, TENANT.value(), OWNER.userId(), "Desk Prod", "desk prod", null,
				INVOKER_KEY, 30, true, null, List.of(), List.of(), null, List.of(), revision);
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
	 * The store with the number {@link #failingStore} fails, and no secret is kept for it. It records each successful
	 * store and each delete in {@link #writes}, in their order, and a test adds the conditional update to the same list.
	 * A delete of a secret ID in {@link #failingDeletes} fails, and the secret stays. A read fails the test: no operation
	 * of the service decrypts a secret.
	 */
	private static final class RecordingSecrets implements SecretProvider {

		private final List<SecretReference> stored = new ArrayList<>();

		private final Map<SecretReference, String> kept = new LinkedHashMap<>();

		private final List<byte[]> plaintexts = new ArrayList<>();

		/** Each successful store, each delete and each recorded update, in their order. */
		private final List<String> writes = new ArrayList<>();

		/** The secret IDs whose delete fails. */
		private final Set<String> failingDeletes = new HashSet<>();

		private int stores;

		/** The number of the store that fails, from 1; 0 for no failure. */
		private int failingStore;

		/** A secret that the storage holds before the test, for example a secret of a stored connector. */
		void keep(SecretReference reference, String value) {
			kept.put(reference, value);
		}

		@Override
		public SecretReference store(TenantId owner, byte[] plaintext) {
			stores++;
			plaintexts.add(plaintext);
			if (stores == failingStore) {
				throw new IllegalStateException(SECRET_FAILURE);
			}
			SecretReference reference = new SecretReference(owner, secretId(stores));
			stored.add(reference);
			kept.put(reference, new String(plaintext, StandardCharsets.UTF_8));
			writes.add(storeOf(stores));
			return reference;
		}

		@Override
		public byte[] read(SecretReference reference) {
			throw new AssertionError("No operation of the service reads a secret.");
		}

		@Override
		public void delete(SecretReference reference) {
			writes.add(deleteOf(reference.id()));
			if (failingDeletes.contains(reference.id())) {
				throw new IllegalStateException(DELETE_FAILURE);
			}
			kept.remove(reference);
		}

	}

}
