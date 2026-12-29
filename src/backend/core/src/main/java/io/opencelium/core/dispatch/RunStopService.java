package io.opencelium.core.dispatch;

import io.opencelium.core.auth.UserPrincipal;

public interface RunStopService {

	RunStopResult stop(UserPrincipal sender, String run);

}
