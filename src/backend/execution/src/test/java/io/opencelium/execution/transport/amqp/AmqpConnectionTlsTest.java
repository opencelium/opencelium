package io.opencelium.execution.transport.amqp;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;

import io.opencelium.execution.testsupport.LocalRabbitMq;
import io.opencelium.execution.testsupport.LocalRabbitMq.BrokerUser;
import io.opencelium.execution.testsupport.fake.BrokerRelay;
import io.opencelium.execution.testsupport.fixture.ServerTls;
import io.opencelium.execution.testsupport.fixture.TestCa;
import io.opencelium.execution.testsupport.fixture.TestCa.ServerCertificate;

import static io.opencelium.execution.transport.amqp.AmqpConnectionState.CERTIFICATE_REFUSED;
import static io.opencelium.execution.transport.amqp.AmqpConnectionState.CONNECTED;
import static io.opencelium.execution.transport.amqp.AmqpConnectionState.NOT_REACHABLE;
import static org.junit.jupiter.api.Assertions.assertEquals;

/// A relay with TLS stands between the connection and RabbitMQ. With TLS, the connection sends its password only after it
/// accepted the certificate and the host name in it.
class AmqpConnectionTlsTest {

	/// On most computers this is 127.0.0.1 and ::1, and the relay listens at the first one only. So the last failure of the 2
	/// addresses is that nothing listens, and not the refused certificate.
	private static final String HOST = "localhost";

	private static LocalRabbitMq broker;

	private static BrokerUser user;

	private static TestCa ca;

	private static TestCa otherCa;

	private final AtomicInteger readPasswords = new AtomicInteger();

	@BeforeAll
	static void makeTheVirtualHostAndTheCas(@TempDir Path directory) {
		broker = new LocalRabbitMq(AmqpConnectionTlsTest.class);
		user = broker.newUser();
		ca = new TestCa(directory);
		otherCa = new TestCa(directory);
	}

	@AfterAll
	static void deleteTheVirtualHost() {
		broker.close();
	}

	@Test
	void connectGivesConnectedWhenTheCaCertificateSignedTheCertificateOfTheBroker() {
		try (BrokerRelay relay = relayWith(ca.certificateFor(HOST));
				AmqpConnection connection = connectionWithTls(relay, ca.certificate())) {
			connection.connect();

			assertEquals(CONNECTED, connection.state());
		}
	}

	static Stream<Arguments> certificatesThatAreNotTrusted() {
		return Stream.of(Arguments.of("a CA that Java does not know", ca.certificateFor(HOST), null),
				Arguments.of("another CA than the one of the values", ca.certificateFor(HOST), otherCa.certificate()),
				Arguments.of("another host name", ca.certificateFor("rabbit.internal"), ca.certificate()),
				Arguments.of("an expired certificate", ca.expiredCertificateFor(HOST), ca.certificate()));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("certificatesThatAreNotTrusted")
	void connectGivesCertificateRefusedAndSendsNoPasswordWhenTheCertificateIsNotTrusted(String reason,
			ServerCertificate shown, @Nullable String caCertificates) {
		try (BrokerRelay relay = relayWith(shown);
				AmqpConnection connection = connectionWithTls(relay, caCertificates)) {
			connection.connect();

			assertEquals(CERTIFICATE_REFUSED, connection.state(), reason);
			assertEquals(0, readPasswords.get(), "the reads of the password");
		}
	}

	/// Else a person in the network who answers without TLS gets the password.
	@Test
	void connectGivesNotReachableAndSendsNoPasswordWhenTheBrokerAnswersWithoutTls() {
		try (BrokerRelay relay = new BrokerRelay(broker.host(), broker.port());
				AmqpConnection connection = connectionWithTls(relay, ca.certificate())) {
			connection.connect();

			assertEquals(NOT_REACHABLE, connection.state());
			assertEquals(0, readPasswords.get(), "the reads of the password");
		}
	}

	@ParameterizedTest
	@CsvSource({ "true, 5671", "false, 5672" })
	void portOrDefaultGives5671WithTlsAnd5672WithoutTlsWhenTheValuesHaveNoPort(boolean tls, int expected) {
		assertEquals(expected, valuesWith(null, tls).portOrDefault());
	}

	@ParameterizedTest
	@CsvSource({ "true, 5672", "false, 5671" })
	void portOrDefaultGivesTheGivenPortWhenTheValuesHaveOne(boolean tls, int port) {
		assertEquals(port, valuesWith(port, tls).portOrDefault());
	}

	private static AmqpConnectionValues valuesWith(@Nullable Integer port, boolean tls) {
		return new AmqpConnectionValues("rabbit.internal", port, "/", "oc", tls, null);
	}

	private static BrokerRelay relayWith(ServerCertificate shown) {
		return new BrokerRelay(broker.host(), broker.port(), ServerTls.of(shown));
	}

	private AmqpConnection connectionWithTls(BrokerRelay relay, @Nullable String caCertificates) {
		AmqpConnectionValues values = new AmqpConnectionValues(HOST, relay.port(), broker.virtualHost(), user.name(), true,
				caCertificates);
		return AmqpConnection.ofAWorker(values, () -> {
			readPasswords.incrementAndGet();
			return user.password().getBytes(StandardCharsets.UTF_8);
		}, UUID.randomUUID().toString(), _ -> {
		});
	}

}
