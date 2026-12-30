package io.opencelium.core.testsupport;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.springframework.context.SmartLifecycle;
import org.springframework.test.context.junit.jupiter.SpringExtension;

/// For a test that compares all collections or records each query of the database: core reads and writes the times of the
/// schedules and the run queue also without a request, so this work can fall into the step of the test. The work stays
/// off for the class, so no run of it gets a turn.
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Documented
@ExtendWith(WithoutBackgroundWork.Stop.class)
public @interface WithoutBackgroundWork {

	final class Stop implements BeforeEachCallback {

		@Override
		public void beforeEach(ExtensionContext test) {
			SpringExtension.getApplicationContext(test)
				.getBeansOfType(SmartLifecycle.class)
				.values()
				.stream()
				.filter(work -> work.getClass().getPackageName().startsWith("io.opencelium."))
				// A second stop of the run queue waits 10 seconds for the turns that the first one took.
				.filter(SmartLifecycle::isRunning)
				.forEach(SmartLifecycle::stop);
		}

	}

}
