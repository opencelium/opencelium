package io.opencelium.worker;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;

import io.opencelium.common.transport.JobMessageTransport;
import io.opencelium.execution.engine.intake.RunIntake;
import io.opencelium.execution.script.ScriptEngine;
import io.opencelium.execution.secrets.JobMessageOpen;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
class WorkerApplicationTest {

	@Autowired
	ApplicationContext context;

	@Test
	void contextLoads() {
	}

	/** Nothing gives a worker the keys of an engine and the reports of a run, so these objects belong to core only. */
	@ParameterizedTest
	@ValueSource(classes = { RunIntake.class, JobMessageOpen.class, JobMessageTransport.class })
	void contextHasNoWayToAcceptAJobMessageWhenTheWorkerStarts(Class<?> type) {
		assertThat(context.getBeanNamesForType(type)).isEmpty();
	}

	/** Only core examines the code of a script, at a save. A worker scans the package of the script engine too. */
	@Test
	void contextHasNoScriptEngineWhenTheWorkerStarts() {
		assertThat(context.getBeanNamesForType(ScriptEngine.class)).isEmpty();
	}

}
