package io.opencelium.worker;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.mock.env.MockEnvironment;

import io.opencelium.execution.testsupport.fixture.TestCa;
import io.opencelium.execution.transport.amqp.AmqpConnectionValues;
import io.opencelium.startup.BootstrapPropertyException;
import io.opencelium.worker.config.BootstrapProperties;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

class WorkerPropertiesTest {

	private static final String NAME = "opencelium.worker.name";

	private static final String CA_CERTIFICATE_FILE = "opencelium.worker.broker-ca-certificate-file";

	private static final String HOST = "spring.rabbitmq.host";

	private static final String PORT = "spring.rabbitmq.port";

	private static final String PASSWORD = "spring.rabbitmq.password";

	private static final String TLS = "spring.rabbitmq.ssl.enabled";

	@TempDir
	Path directory;

	private final Map<String, String> yml = new LinkedHashMap<>();

	private final Map<String, Object> environmentVariables = new LinkedHashMap<>();

	@BeforeEach
	void setACorrectValueForEachPropertyWithADefaultAndForTheHost() {
		yml.put(NAME, "worker-1");
		yml.put("opencelium.data-dir", directory.toString());
		yml.put(HOST, "rabbit.internal");
		yml.put(PORT, "5671");
		yml.put("spring.rabbitmq.virtual-host", "/");
		yml.put("spring.rabbitmq.ssl.enabled", "true");
	}

	@Test
	void fromGivesTheValueOfEachPropertyWhenEachOneIsSet() throws IOException {
		String caCertificate = new TestCa(directory).certificate();
		Path caCertificateFile = Files.writeString(directory.resolve("company-ca.pem"), caCertificate);
		yml.put(PORT, "5673");
		yml.put("spring.rabbitmq.virtual-host", "oc");
		yml.put("spring.rabbitmq.username", "oc-worker");
		yml.put(CA_CERTIFICATE_FILE, caCertificateFile.toString());

		WorkerProperties properties = properties();

		assertThat(properties.name()).isEqualTo("worker-1");
		assertThat(properties.dataDir()).isEqualTo(directory);
		assertThat(properties.broker())
			.isEqualTo(new AmqpConnectionValues("rabbit.internal", 5673, "oc", "oc-worker", true, caCertificate));
	}

	@Test
	void fromGivesNoUsernameAndNoCaCertificateWhenTheyAreNotSet() {
		assertThat(properties().broker())
			.isEqualTo(new AmqpConnectionValues("rabbit.internal", 5671, "/", null, true, null));
	}

	@Test
	void fromGivesAConnectionWithoutTlsWhenTlsIsOff() {
		yml.put("spring.rabbitmq.ssl.enabled", "false");

		assertThat(properties().broker().tls()).isFalse();
	}

	@Test
	void fromNamesTheHostWhenItIsNotSet() {
		yml.remove(HOST);

		assertRefused(HOST);
	}

	@Test
	void fromNamesTheHostWhenItIsEmpty() {
		yml.put(HOST, "");

		assertRefused(HOST);
	}

	@ParameterizedTest
	@ValueSource(strings = { "0", "65536", "-1", "amqps" })
	void fromNamesThePortWhenItIsNotANumberFrom1To65535(String port) {
		yml.put(PORT, port);

		assertRefused(PORT);
	}

	@ParameterizedTest
	@ValueSource(strings = { "1", "65535" })
	void fromGivesThePortWhenItIsTheLowestOrTheHighestOne(String port) {
		yml.put(PORT, port);

		assertThat(properties().broker().port()).isEqualTo(Integer.parseInt(port));
	}

	/// A typing error must not turn TLS off.
	@Test
	void fromNamesThePropertyOfTlsWhenItsValueIsNotATruthValue() {
		yml.put("spring.rabbitmq.ssl.enabled", "flase");

		assertRefused("spring.rabbitmq.ssl.enabled");
	}

	@ParameterizedTest
	@CsvSource({ "spring.rabbitmq.ssl.validate-server-certificate, false, true",
			"spring.rabbitmq.ssl.verify-hostname, false, true",
			"spring.rabbitmq.ssl.validate-server-certificate, false, false",
			"spring.rabbitmq.ssl.verify-hostname, false, false",
			"spring.rabbitmq.ssl.validate-server-certificate, off, true",
			"spring.rabbitmq.ssl.verify-hostname, off, true" })
	void fromNamesThePropertyWhenItStopsTheCheckOfTheCertificate(String property, String value, String tls) {
		yml.put(property, value);
		yml.put("spring.rabbitmq.ssl.enabled", tls);

		assertRefused(property);
	}

	@ParameterizedTest
	@CsvSource({ "SPRING_RABBITMQ_SSL_VALIDATESERVERCERTIFICATE, spring.rabbitmq.ssl.validate-server-certificate",
			"SPRING_RABBITMQ_SSL_VERIFYHOSTNAME, spring.rabbitmq.ssl.verify-hostname" })
	void fromNamesThePropertyWhenAnEnvironmentVariableStopsTheCheckOfTheCertificate(String variable, String property) {
		environmentVariables.put(variable, "false");

		assertRefused(property);
	}

	static Stream<Arguments> namesWithABadForm() {
		return Stream.of(Arguments.of("no character", ""), Arguments.of("256 characters", "n".repeat(256)),
				Arguments.of("a space at the start", " worker"), Arguments.of("a space at the end", "worker "),
				Arguments.of("a line feed", "wor\nker"), Arguments.of("the control character 7", "wor\u0007ker"),
				Arguments.of("the control character 127", "wor\u007fker"),
				Arguments.of("an invisible character at the end", "worker-1\u200b"));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("namesWithABadForm")
	void fromNamesTheWorkerNameWhenItsFormIsBad(String form, String name) {
		yml.put(NAME, name);

		assertRefused(NAME);
	}

	static Stream<Arguments> namesWithACorrectForm() {
		return Stream.of(Arguments.of("1 character", "w"), Arguments.of("255 characters", "n".repeat(255)),
				Arguments.of("spaces inside", "Worker 1 (M\u00fcnchen)"));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("namesWithACorrectForm")
	void fromGivesTheWorkerNameWhenItsFormIsCorrect(String form, String name) {
		yml.put(NAME, name);

		assertThat(properties().name()).isEqualTo(name);
	}

	@Test
	void fromNamesThePropertyOfTheCaCertificateWhenTheFileDoesNotExist() {
		yml.put(CA_CERTIFICATE_FILE, directory.resolve("absent.pem").toString());

		assertRefused(CA_CERTIFICATE_FILE);
	}

	/// By mistake, the file can be the one with the private key of the company.
	@Test
	void fromShowsNoContentOfTheFileWhenItHasNoCertificate() throws IOException {
		String content = "Content-" + UUID.randomUUID();
		yml.put(CA_CERTIFICATE_FILE, Files.writeString(directory.resolve("other.pem"), content).toString());

		assertRefused(CA_CERTIFICATE_FILE);
		assertThatThrownBy(this::properties).satisfies(failure -> assertThat(messagesOf(failure)).doesNotContain(content));
	}

	/// The `Binder` of Spring gives a placeholder without a value as it is. So without this check, a worker that lost its env
	/// file uses the placeholder as its host or sends it as its password.
	@ParameterizedTest
	@ValueSource(strings = { HOST, PASSWORD })
	void fromNamesThePropertyWhenItsPlaceholderHasNoValue(String property) {
		yml.put(property, "${OC_ABSENT_VALUE}");

		assertRefused(property);
	}

	/// The yml file is readable by a group, so the error must not send the admin there with the password.
	@Test
	void fromSendsToTheEnvFileWhenThePlaceholderOfThePasswordHasNoValue() {
		yml.put(PASSWORD, "${OC_ABSENT_VALUE}");

		assertThatThrownBy(this::properties).isInstanceOfSatisfying(BootstrapPropertyException.class,
				failure -> assertThat(failure.action()).hasValueSatisfying(
						action -> assertThat(action).contains("opencelium.env").doesNotContain("application.yml")));
	}

	/// Each other text can be a password, so the error shows nothing of it, also not the name between the braces.
	@Test
	void fromNamesTheVariableWhenThePasswordIsOnlyItsPlaceholderAndShowsNoOtherText() {
		String start = "Pw-" + UUID.randomUUID();
		String end = "x" + UUID.randomUUID();
		String password = start + "${" + end + "}";

		yml.put(PASSWORD, password);
		assertThat(errorOfTheStart()).doesNotContain(start).doesNotContain(end);

		yml.put(PASSWORD, "${" + end + "}");
		assertThat(errorOfTheStart()).doesNotContain(end);

		yml.put(PASSWORD, "${OC_BROKER_PASSWORD}");
		environmentVariables.put("OC_BROKER_PASSWORD", password);
		assertThat(errorOfTheStart()).doesNotContain(start).doesNotContain(end);

		environmentVariables.remove("OC_BROKER_PASSWORD");
		assertThat(errorOfTheStart()).contains("OC_BROKER_PASSWORD");
	}

	@Test
	void passwordKeepsThePlaceholderAsTextWhenItIsEscaped() {
		yml.put(PASSWORD, "pa\\${x}ss");

		assertThatCode(this::properties).doesNotThrowAnyException();
		assertThat(WorkerProperties.password(environment())).asString(StandardCharsets.UTF_8).isEqualTo("pa${x}ss");
	}

	/// The setting of core takes the PEM text, so an admin can put the text here, also with the private key.
	@Test
	void fromShowsNoValueWhenThePropertyOfTheFileHasThePemText() {
		String key = "Key-" + UUID.randomUUID();
		yml.put(CA_CERTIFICATE_FILE, "-----BEGIN PRIVATE KEY-----\n" + key + "\n-----END PRIVATE KEY-----\n");

		assertRefused(CA_CERTIFICATE_FILE);
		assertThatThrownBy(this::properties).satisfies(failure -> assertThat(messagesOf(failure)).doesNotContain(key));
	}

	static Stream<Arguments> badTextsWithTheErrorOfTheStart() {
		String badName = "opencelium.worker.name must have 1 to 255 characters without a control character or an invisible"
				+ " character. It can have normal spaces, but not at its start or end.";
		String badHost = "spring.rabbitmq.host is not a host name or an IP address.";
		String badPort = "spring.rabbitmq.port is not a number from 1 to 65535.";
		return Stream.of(check(NAME, BootstrapProperties::name, "worker-1\u200b", badName),
				check(NAME, BootstrapProperties::name, "n".repeat(256), badName),
				check(HOST, BootstrapProperties::host, "rabbit internal", badHost),
				check(HOST, BootstrapProperties::host, "amqps://rabbit.internal", badHost),
				check(PORT, BootstrapProperties::port, "0", badPort), check(PORT, BootstrapProperties::port, "65536", badPort),
				check(PORT, BootstrapProperties::port, "amqps", "spring.rabbitmq.port does not have a valid value."),
				check(TLS, BootstrapProperties::tls, "flase", "spring.rabbitmq.ssl.enabled does not have a valid value."));
	}

	/// The setup calls the check of 1 text, and the start reads all properties.
	@ParameterizedTest(name = "[{index}] {0}")
	@MethodSource("badTextsWithTheErrorOfTheStart")
	void checkOfATextGivesTheErrorOfTheStartWhenTheTextIsBad(String property, Function<String, Object> check, String text,
			String error) {
		yml.put(property, text);

		assertThatThrownBy(this::properties).isInstanceOf(BootstrapPropertyException.class).hasMessage(error);
		assertThatThrownBy(() -> check.apply(text)).isInstanceOfSatisfying(BootstrapPropertyException.class,
				failure -> assertThat(failure.propertyName()).isEqualTo(property)).hasMessage(error);
	}

	private static Arguments check(String property, Function<String, Object> check, String text, Object result) {
		return Arguments.of(property, check, text, result);
	}

	private void assertRefused(String property) {
		assertThatThrownBy(this::properties).isInstanceOfSatisfying(BootstrapPropertyException.class,
				failure -> assertThat(failure.propertyName()).isEqualTo(property));
	}

	private String errorOfTheStart() {
		BootstrapPropertyException failure = catchThrowableOfType(BootstrapPropertyException.class, this::properties);
		assertThat(failure).as("the failure of the start").isNotNull();
		return messagesOf(failure) + failure.action().orElse("");
	}

	private static String messagesOf(Throwable failure) {
		StringBuilder messages = new StringBuilder();
		for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
			messages.append(cause.getMessage()).append('\n');
		}
		return messages.toString();
	}

	private WorkerProperties properties() {
		return WorkerProperties.from(environment());
	}

	private MockEnvironment environment() {
		var environment = new MockEnvironment();
		yml.forEach(environment::setProperty);
		environment.getPropertySources()
			.addFirst(new SystemEnvironmentPropertySource(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
					environmentVariables));
		return environment;
	}

}
