package io.opencelium.core.dispatch.job;

import java.util.HashMap;
import java.util.Map;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

import io.opencelium.common.invoker.Operation;
import io.opencelium.common.transport.CiphertextPlace;
import io.opencelium.common.transport.ConnectorData;
import io.opencelium.common.transport.GlobalVariableData;
import io.opencelium.common.transport.JobMessage;
import io.opencelium.common.transport.ProxyData;
import io.opencelium.common.transport.RunLimits;
import io.opencelium.common.transport.RunStartData;
import io.opencelium.core.connector.runs.RunConnector;
import io.opencelium.core.dispatch.shared.RunLimitSettings;
import io.opencelium.core.monitoring.RunAtItsTurn;
import io.opencelium.core.proxy.ProxyForRun;
import io.opencelium.core.secrets.run.JobMessageSeal;
import io.opencelium.core.secrets.run.RunSecrets;
import io.opencelium.core.secrets.run.SecretNotReadableException;
import io.opencelium.core.settings.SettingReader;
import io.opencelium.core.tenant.CurrentTenant;
import io.opencelium.core.variables.runs.RunGlobalVariable;
import io.opencelium.core.workflow.ConnectorUse;
import io.opencelium.core.workflow.WorkflowForStart;

@Service
class RunJobMessages {

	private static final Log log = LogFactory.getLog(RunJobMessages.class);

	private final CurrentTenant currentTenant;

	private final SettingReader settings;

	private final JobMessageSeal seal;

	RunJobMessages(CurrentTenant currentTenant, SettingReader settings, JobMessageSeal seal) {
		this.currentTenant = currentTenant;
		this.settings = settings;
		this.seal = seal;
	}

	byte[] make(RunAtItsTurn atItsTurn, WorkflowForStart workflow, RunCheckResult checked,
			@Nullable RunStartData startData) {
		String run = atItsTurn.run();
		return seal.seal(run, secrets -> {
			Map<String, ConnectorData> connectors = new HashMap<>();
			checked.connectors()
				.forEach((key, connector) -> connectors.put(key, withCiphertexts(run, key, connector, secrets)));
			Map<String, GlobalVariableData> globalVariables = new HashMap<>();
			checked.globalVariables()
				.forEach((name, variable) -> globalVariables.put(name, withCiphertext(run, name, variable, secrets)));
			return new JobMessage(run, currentTenant.get(), atItsTurn.startedBy().kind(), atItsTurn.startBefore(),
					workflow.nodes(), workflow.order(), connectors, operationsOf(workflow, checked.connectors()),
					globalVariables, withCiphertext(run, checked.globalProxy(), secrets), workflow.settings(), limits(),
					startData);
		});
	}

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
				data.timeoutSeconds(), data.tlsCertificateCheck(), proxy, data.limits(), data.refusalRules(),
				ciphertexts);
	}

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

	/** The text of the exception holds no secret and no secret ID. */
	private static void warn(String run, String secret, SecretNotReadableException notReadable) {
		log.warn("The run " + run + " failed at its turn: core cannot read " + secret + ". "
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
				settings.integer(RunLimitSettings.MAX_SCRIPT_MEMORY_MB),
				settings.integer(RunLimitSettings.MAX_DOWNTIME_HOURS),
				settings.integer(RunLimitSettings.MAX_CRASHES));
	}

}
