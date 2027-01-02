package io.opencelium.worker;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

import io.opencelium.worker.setup.WorkerSetup;

@SpringBootApplication(scanBasePackages = {"io.opencelium.worker", "io.opencelium.execution"})
public class WorkerApplication {

	public static void main(String[] args) {
		WorkerSetup.launcher()
				.launch(args, springArgs -> SpringApplication.run(WorkerApplication.class, springArgs))
				.ifPresent(System::exit);
	}

}
