package io.opencelium.core.user.admin;

sealed interface DeleteResult {

	record Deleted() implements DeleteResult {

	}

	record NotFound() implements DeleteResult {

	}

	record OwnDelete() implements DeleteResult {

	}

	record UnknownNewOwner() implements DeleteResult {

	}

}
