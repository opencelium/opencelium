package io.opencelium.core.auth.oidc;

import java.net.URI;

sealed interface OidcLoginOutcome {

	URI target();

	record LoginCode(String loginCode) implements OidcLoginOutcome {

		/** After the {@code #}, because the browser sends that part to no server. */
		private static final String CODE_PARAMETER = "#code=";

		@Override
		public URI target() {
			return URI.create(OidcLoginError.FRONTEND_PATH + CODE_PARAMETER + loginCode);
		}

		@Override
		public String toString() {
			return "LoginCode[loginCode=****]";
		}

	}

	record Refused(OidcLoginError error) implements OidcLoginOutcome {

		@Override
		public URI target() {
			return error.target();
		}

	}

}
