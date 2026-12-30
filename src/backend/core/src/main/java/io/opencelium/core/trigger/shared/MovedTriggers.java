package io.opencelium.core.trigger.shared;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Predicate;

import org.apache.commons.logging.Log;

public final class MovedTriggers {

	private MovedTriggers() {
	}

	/// `switchedOn` gives the workflow key of each trigger that is on, by the trigger key. `switchOff` gives false when
	/// the trigger is gone or off already.
	public static void switchOff(Map<String, String> switchedOn, Predicate<String> switchOff, String noun, Log log) {
		Map<String, String> switchedOff = new LinkedHashMap<>();
		try {
			switchedOn.forEach((key, workflowKey) -> {
				if (switchOff.test(key)) {
					switchedOff.put(key, workflowKey);
				}
			});
		}
		finally {
			// Also after an error in a later write: the next try does not find the written triggers any more.
			if (!switchedOff.isEmpty()) {
				log.info(WriteLogText.of("The move to a new owner switched off", noun, switchedOff.keySet().stream(),
						switchedOff.values().stream()));
			}
		}
	}

}
