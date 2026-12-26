package io.opencelium.core.dispatch.job;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.springframework.stereotype.Service;

import io.opencelium.common.invoker.Operation;
import io.opencelium.common.transport.CiphertextPlace;
import io.opencelium.common.transport.ConnectorData;
import io.opencelium.common.transport.GlobalVariableData;
import io.opencelium.common.transport.JobMessage;
import io.opencelium.common.transport.ProxyData;
import io.opencelium.common.transport.RunLimits;
import io.opencelium.core.connector.runs.RunConnector;
import io.opencelium.core.dispatch.shared.RunLimitSettings;
import io.opencelium.core.monitoring.StartedBy;
import io.opencelium.core.proxy.ProxyForRun;
import io.opencelium.core.secrets.run.JobMessageSeal;
import io.opencelium.core.secrets.run.RunSecrets;
import io.opencelium.core.secrets.run.SecretNotReadableException;
import io.opencelium.core.settings.SettingReader;
import io.opencelium.core.tenant.CurrentTenant;
import io.opencelium.core.variables.runs.RunGlobalVariable;
import io.opencelium.core.workflow.ConnectorUse;
import io.opencelium.core.workflow.WorkflowForStart;

/**
 * Makes the job message of a run: it gathers the data that the engine needs, and the seal of the secrets feature makes the
 * bytes for the transport from them. During the seal, that feature also reads each secret of a connector, of a global
 * variable and of the global proxy, and encrypts it for its place in the data, so this class reads nothing from the
 * secret storage. It reads the limits of the run from the installation settings at each call, so a change of a limit
 * applies only to later runs.
 */
@Service
public class RunJobMessages {

	private static final Log log = LogFactory.getLog(RunJobMessages.class);

	private final CurrentTenant currentTenant;

	private final SettingReader settings;

	private final JobMessageSeal seal;

	RunJobMessages(CurrentTenant currentTenant, SettingReader settings, JobMessageSeal seal) {
		this.currentTenant = currentTenant;
		this.settings = settings;
		this.seal = seal;
	}

	/**
	 * @param run         the run ID
	 * @param workflow    the workflow of the current tenant, which passed the checks before the run
	 * @param checked     the result of these checks without an error: the connectors and the global variables of the nodes,
	 *                    and the global proxy for the raw request nodes
	 * @param startedBy   who starts the run; the job message has the kind only
	 * @param startBefore the latest start time, exactly as the run record has it
	 * @return the bytes for the transport
	 * @throws io.opencelium.core.secrets.run.JobMessageTooLargeException when the data of the run is above the limit
	 * @throws SecretNotReadableException                                 when a secret of the run does not exist or does
	 *                                                                    not decrypt; the log then has 1 warning that
	 *                                                                    names the connector, the global variable or the
	 *                                                                    global proxy with the secret
	 * @throws IllegalStateException                                      when the value of a setting is unreadable
	 */
	public byte[] make(String run, WorkflowForStart workflow, RunCheckResult checked, StartedBy startedBy,
			Instant startBefore) {
		return seal.seal(run, secrets -> {
			Map<String, ConnectorData> connectors = new HashMap<>();
			checked.connectors()
				.forEach((key, connector) -> connectors.put(key, withCiphertexts(run, key, connector, secrets)));
			Map<String, GlobalVariableData> globalVariables = new HashMap<>();
			checked.globalVariables()
				.forEach((name, variable) -> globalVariables.put(name, withCiphertext(run, name, variable, secrets)));
			return new JobMessage(run, currentTenant.get(), startedBy.kind(), startBefore, workflow.nodes(),
					workflow.order(), connectors, operationsOf(workflow, checked.connectors()), globalVariables,
					withCiphertext(run, checked.globalProxy(), secrets), workflow.settings(), limits());
		});
	}

	/**
	 * The data of the connector with the ciphertext of each secret. 2 connectors with 1 proxy get 2 ciphertexts.
	 * <p>
	 * The first secret that core cannot read ends the start, and the warning tells the operator where to give a value again.
	 * It names the proxy too, because the password can be the one of the global proxy.
	 */
	private static ConnectorData withCiphertexts(String run, String key, RunConnector.Usable connector,
			RunSecrets secrets) {
		Map<String, String> ciphertexts = new HashMap<>();
		ConnectorData data = connector.data();
		ProxyData proxy = data.proxy();
		try {
			connector.secrets()
				.forEach((item, secret) -> ciphertexts.put(item,
						secrets.encrypt(secret, CiphertextPlace.ofItem(key, item))));
			connector.secretTexts()
				.forEach((item, text) -> ciphertexts.put(item, secrets.encrypt(text, CiphertextPlace.ofItem(key, item))));
			if (connector.proxyPassword() != null) {
				proxy = withPassword(proxy,
						secrets.encrypt(connector.proxyPassword(), CiphertextPlace.ofProxyPassword(key)));
			}
		}
		catch (SecretNotReadableException notReadable) {
			warn(run, "a secret of the connector " + key + " or of its proxy", notReadable);
			throw notReadable;
		}
		return new ConnectorData(data.config(), data.authentication(), data.publicValues(), data.acceptedAddresses(),
				data.timeoutSeconds(), data.tlsCertificateCheck(), proxy, ciphertexts);
	}

	/** The data of the global variable, with the ciphertext in place of the value for a secret one. */
	private static GlobalVariableData withCiphertext(String run, String name, RunGlobalVariable.Usable variable,
			RunSecrets secrets) {
		if (variable.secret() == null) {
			return variable.data();
		}
		try {
			return new GlobalVariableData(null,
					secrets.encrypt(variable.secret(), CiphertextPlace.ofGlobalVariable(name)),
					variable.data().addresses());
		}
		catch (SecretNotReadableException notReadable) {
			warn(run, "the secret global variable " + name, notReadable);
			throw notReadable;
		}
	}

	/**
	 * The global proxy for the raw request nodes, with the ciphertext of its password. A connector that goes through the
	 * same proxy has a ciphertext of its own.
	 *
	 * @param globalProxy {@code null} for a run without it
	 */
	private static ProxyData withCiphertext(String run, ProxyForRun globalProxy, RunSecrets secrets) {
		if (globalProxy == null || globalProxy.password() == null) {
			return globalProxy == null ? null : globalProxy.proxy();
		}
		try {
			return withPassword(globalProxy.proxy(),
					secrets.encrypt(globalProxy.password(), CiphertextPlace.ofGlobalProxyPassword()));
		}
		catch (SecretNotReadableException notReadable) {
			warn(run, "the password of the global proxy", notReadable);
			throw notReadable;
		}
	}

	private static ProxyData withPassword(ProxyData proxy, String ciphertext) {
		return new ProxyData(proxy.url(), proxy.username(), ciphertext, proxy.noProxyHosts());
	}

	/** Tells the operator where to give a value again. The text of the exception holds no secret. */
	private static void warn(String run, String secret, SecretNotReadableException notReadable) {
		log.warn("The run " + run + " failed at its start: core cannot read " + secret + ". "
				+ notReadable.getMessage());
	}

	/** By the alias of the node, because 2 nodes with 1 operation ID can have connectors with different invokers. */
	private static Map<String, Operation> operationsOf(WorkflowForStart workflow,
			Map<String, RunConnector.Usable> connectors) {
		Map<String, Operation> operations = new HashMap<>();
		for (ConnectorUse use : workflow.connectors()) {
			Operation operation = connectors.get(use.connector()).operations().get(use.operation());
			if (operation != null) {
				operations.put(use.alias(), operation);
			}
		}
		return operations;
	}

	private RunLimits limits() {
		return new RunLimits(settings.integer(RunLimitSettings.MAX_RESPONSE_SIZE_MB),
				settings.integer(RunLimitSettings.MAX_PATH_SECONDS),
				settings.integer(RunLimitSettings.MAX_PATH_MEMORY_MB),
				settings.integer(RunLimitSettings.MAX_EXPRESSION_MEMORY_MB),
				settings.integer(RunLimitSettings.MAX_EXPRESSION_SECONDS),
				settings.integer(RunLimitSettings.MAX_PAGES),
				settings.integer(RunLimitSettings.MAX_SCRIPT_SECONDS),
				settings.integer(RunLimitSettings.MAX_SCRIPT_MEMORY_MB));
	}

}
