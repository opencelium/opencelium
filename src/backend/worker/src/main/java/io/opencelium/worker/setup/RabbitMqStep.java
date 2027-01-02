package io.opencelium.worker.setup;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Stream;

import io.opencelium.execution.transport.amqp.AmqpConnectionValues;
import io.opencelium.startup.setup.prompt.Prompter;
import io.opencelium.startup.setup.steps.SetupStep;
import io.opencelium.startup.setup.values.EnvironmentSnapshot;
import io.opencelium.startup.setup.values.SetupProperty;
import io.opencelium.startup.setup.values.SetupValue;
import io.opencelium.worker.config.BootstrapProperties;

final class RabbitMqStep implements SetupStep<WorkerAnswers> {

	private static final String HOST_HELP = "The host name or the IP address of the RabbitMQ server, without the port,"
			+ " for example rabbit.example.com.";

	private static final String TLS_HELP = "With TLS, the connection to RabbitMQ is encrypted, and the worker checks the"
			+ " certificate of RabbitMQ.";

	private static final String CA_CERTIFICATE_HELP = """
			The PEM file with the CA certificate of your company, if it signed the certificate of RabbitMQ.
			When the brackets are empty, Enter uses the CA certificates of Java.""";

	private static final String PORT_HELP = "The port that RabbitMQ listens on. The default depends on TLS.";

	private static final String VIRTUAL_HOST_HELP = """
			The virtual host of RabbitMQ. It must be the one that OpenCelium uses, else the worker does not show in
			the worker list.""";

	private static final String USERNAME_HELP = """
			The broker username of the worker. It needs the permissions configure, write and read for
			^opencelium\\.""";

	private static final SetupProperty PASSWORD = SetupProperty.secret(BootstrapProperties.PASSWORD,
			BootstrapProperties.PASSWORD_VARIABLE);

	@Override
	public String name() {
		return "RabbitMQ";
	}

	/// Without the broker password, which has no key in a setup file.
	@Override
	public List<SetupValue<?>> values() {
		return List.of(host(), tls(), caCertificateFile(), port(AmqpConnectionValues.DEFAULT_TLS), virtualHost(),
				username());
	}

	@Override
	public List<String> variables(EnvironmentSnapshot environment) {
		return Stream.concat(SetupStep.super.variables(environment).stream(),
				environment.variableOf(PASSWORD).stream()).toList();
	}

	@Override
	public void run(WorkerAnswers answers, Prompter prompter) {
		answers.ask(host(), prompter);
		boolean tls = answers.ask(tls(), prompter);
		if (tls) {
			SetupValue<String> caCertificateFile = caCertificateFile();
			if (answers.ask(caCertificateFile, prompter).isEmpty()) {
				answers.useCaCertificatesOfJava(caCertificateFile.question());
			}
		}
		answers.ask(port(tls), prompter);
		answers.ask(virtualHost(), prompter);
		answers.ask(username(), prompter);
		answers.ask(password(), prompter);
	}

	private static SetupValue<String> host() {
		return SetupValue.checked("broker-host", "RabbitMQ host", HOST_HELP, "", BootstrapProperties::host)
				.property(SetupProperty.text(BootstrapProperties.HOST));
	}

	private static SetupValue<Boolean> tls() {
		return SetupValue.checked("broker-tls", "TLS", TLS_HELP, yesOrNo(AmqpConnectionValues.DEFAULT_TLS),
				BootstrapProperties::tls)
				.property(SetupProperty.flag(BootstrapProperties.TLS))
				.masked(text -> yesOrNo(BootstrapProperties.tls(text)));
	}

	private static SetupValue<String> caCertificateFile() {
		return SetupValue.checked("broker-ca-certificate-file", "CA certificate", CA_CERTIFICATE_HELP, "",
				RabbitMqStep::checkedCaCertificateFile)
				.property(SetupProperty.text(BootstrapProperties.CA_CERTIFICATE_FILE));
	}

	private static SetupValue<Integer> port(boolean tls) {
		return SetupValue.checked("broker-port", "RabbitMQ port", PORT_HELP,
				String.valueOf(AmqpConnectionValues.defaultPort(tls)), BootstrapProperties::port)
				.property(SetupProperty.number(BootstrapProperties.PORT));
	}

	private static SetupValue<String> virtualHost() {
		return SetupValue.of("broker-virtual-host", "Virtual host", VIRTUAL_HOST_HELP,
				AmqpConnectionValues.DEFAULT_VIRTUAL_HOST, text -> Optional.empty(), Function.<String>identity())
				.property(SetupProperty.text(BootstrapProperties.VIRTUAL_HOST));
	}

	private static SetupValue<String> username() {
		return notEmpty("broker-username", "Broker username", USERNAME_HELP)
				.property(SetupProperty.text(BootstrapProperties.USERNAME));
	}

	private static SetupValue<String> password() {
		// No help text: at this question, "?" is a broker password.
		return notEmpty("broker-password", "Broker password", "").property(PASSWORD);
	}

	private static SetupValue<String> notEmpty(String key, String question, String help) {
		return SetupValue.of(key, question, help, "",
				text -> text.isEmpty() ? Optional.of(question + " cannot be empty.") : Optional.empty(),
				Function.identity());
	}

	/// Empty for the CA certificates of Java. Else an absolute path, so that a start in another directory finds the file.
	private static String checkedCaCertificateFile(String text) {
		if (text.isEmpty()) {
			return text;
		}
		BootstrapProperties.caCertificates(text);
		return Path.of(text).toAbsolutePath().normalize().toString();
	}

	private static String yesOrNo(boolean value) {
		return value ? "yes" : "no";
	}

}
